package edu.algoventure.service;

import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.domain.game.SortOrder;

import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.dto.response.*;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.enums.UserRole;
import edu.algoventure.model.Classroom;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.repository.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only snapshots: previews never issue challenges or accept submissions. */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class InstructorPreviewService {
    private final AccountService accounts;
    private final ClassroomRepository classrooms;
    private final AssignmentRepository assignments;
    private final QuizRepository quizzes;
    private final PortalService portal;
    private final GameService game;
    private final ClassroomScenes scenes;

    public record Preview(LearnerAssignmentResponse assignment, List<LessonRuleResponse> lessonRules) { }

    private String owner(Authentication auth) {
        var account = accounts.byEmail(auth.getName());
        if (!UserRole.INSTRUCTOR.value().equals(account.role())) throw new ResourceNotFoundException();
        return account.id();
    }

    private Classroom requireClass(String owner, String classId) {
        return classrooms.findByIdAndInstructorId(classId, owner).orElseThrow(ResourceNotFoundException::new);
    }

    public List<LearnerClassResponse> classes(Authentication auth) {
        return classrooms.findAllByInstructorIdOrderByCreatedAt(owner(auth)).stream()
            .map(c -> new LearnerClassResponse(c.getId(), c.getName(), "", "",
                c.getArchivedAt() == null ? null : c.getArchivedAt().toInstant().toString(),
                c.getLockedAt() == null ? null : c.getLockedAt().toInstant().toString())).toList();
    }

    public List<LearnerAssignmentResponse> assignments(Authentication auth, String classId) {
        var classroom = requireClass(owner(auth), classId);
        String archivedAt = classroom.getArchivedAt() == null ? null : classroom.getArchivedAt().toInstant().toString();
        var result = new ArrayList<LearnerAssignmentResponse>();
        assignments.findAllByClassId(classId).stream().filter(a -> archivedAt != null || a.getArchivedAt() == null)
            .forEach(a -> result.add(challenge(portal.assignment(a),null,archivedAt,null,null)));
        var papers = quizzes.findAllByClassIdInOrderByCreatedAt(List.of(classId));
        var titles = new HashMap<String,String>();
        papers.forEach(q -> titles.put(q.getId(), q.getTitle()));
        papers.stream().filter(q -> archivedAt != null || q.getArchivedAt() == null)
            .forEach(q -> result.add(quiz(portal.quiz(q),archivedAt,titles.get(q.getParentId()))));
        return List.copyOf(result);
    }

    public Preview assignment(Authentication auth, String id, String lessonId, Integer stage) {
        String owner = owner(auth);
        var assignment = assignments.findById(id);
        LearnerAssignmentResponse content;
        String archivedAt;
        List<LessonRuleResponse> rules;
        if (assignment.isPresent()) {
            var row = assignment.get();
            var classroom = requireClass(owner, row.getClassId());
            archivedAt = classroom.getArchivedAt() == null ? null : classroom.getArchivedAt().toInstant().toString();
            if (archivedAt == null && row.getArchivedAt() != null) throw new ResourceNotFoundException();
            rules = game.lessonRules();
            content = challenge(portal.assignment(row),rules,archivedAt,lessonId,stage);
        } else {
            var row = quizzes.findById(id).orElseThrow(ResourceNotFoundException::new);
            var classroom = requireClass(owner, row.getClassId());
            archivedAt = classroom.getArchivedAt() == null ? null : classroom.getArchivedAt().toInstant().toString();
            if (archivedAt == null && row.getArchivedAt() != null) throw new ResourceNotFoundException();
            if (stage != null || lessonId != null)
                throw ApplicationException.validationFailed("Quiz không có chặng.");
            String parentTitle = row.getParentId()==null ? null : quizzes.findById(row.getParentId())
                    .filter(q -> row.getClassId().equals(q.getClassId())).map(q -> q.getTitle()).orElse(null);
            content = quiz(portal.quiz(row),archivedAt,parentTitle);
            rules = game.lessonRules();
        }
        return new Preview(content, rules);
    }

    private LearnerAssignmentResponse challenge(AssignmentResponse assignment, List<LessonRuleResponse> rules,
            String archivedAt, String lessonId, Integer stage) {
        Map<String, Map<String, Object>> configs = new LinkedHashMap<>(assignment.getLessonConfigs());
        var assigned = new LinkedHashMap<String,List<Integer>>();
        for (String lesson : assignment.getLessonIds())
            assigned.put(lesson,ClassroomResults.stageNumbers(lesson,configs.getOrDefault(lesson,Map.of())));
        if (stage != null || lessonId != null) {
            if (lessonId==null || stage==null || !assigned.getOrDefault(lessonId,List.of()).contains(stage))
                throw ApplicationException.validationFailed("Chặng không có trong đợt giao.");
            // Listing a set is read-only. Entering a specific scene requires the same
            // installed version as learner play, without issuing a board or binding a device.
            scenes.require(lessonId, null, false);
            // Resolve only the chosen level for the generated board, preserving the full
            // list of delivered stages for navigation and the progress denominator.
            var chosen=ClassroomLifecycle.scopedConfigs(List.of(lessonId),configs,Map.of(lessonId,List.of(stage))).get(lessonId);
            var original=configs.get(lessonId);
            if (original!=null && original.get("stages")!=null) chosen.put("stages",original.get("stages"));
            configs.put(lessonId,chosen);
        }
        if (rules != null) {
            for (String lesson : assignment.getLessonIds()) {
                boolean collection = CollectionTrace.supports(lesson);
                boolean searchOrGraph = LessonConfiguration.isSearchOrGraph(lesson);
                if (!searchOrGraph && !AssignmentService.supportsCustomGameplay(lesson)) continue;
                var custom = configs.get(lesson);
                var difficulty = searchOrGraph ? LessonConfiguration.assignedSearchOrGraphDifficulty(lesson, custom)
                    : collection ? CollectionChallengeService.assignedDifficulty(lesson, custom)
                    : custom == null ? GameDifficulty.HARD
                    : GameDifficulty.fromValue(Objects.toString(custom.get("difficulty"), "easy"));
                var rule = rules.stream().filter(r -> r.getId().equals(lesson)).findFirst().orElse(null);
                int defaultLimit = rule == null ? LessonConfiguration.DEFAULT_TIME_SECONDS
                    : rule.getTimeLimitsByDifficulty().getOrDefault(difficulty.value(), rule.getTimeLimit());
                int limit = LessonConfiguration.assignmentTimeLimit(custom).orElse(defaultLimit);
                var resolved = new LinkedHashMap<String, Object>();
                if (custom != null && custom.get("stages") != null) resolved.put("stages",custom.get("stages"));
                resolved.put("timeLimitSeconds", limit);
                configs.put(lesson, resolved);
                if (searchOrGraph) {
                    resolved.put("difficulty", difficulty.value());
                    continue;
                }
                Object input = custom == null || collection && !CollectionTrace.supportsCustomInput(lesson) ? null : custom.get("input");
                boolean generated = input == null;
                if (generated)
                    input = collection ? CollectionChallengeService.createInput(difficulty)
                        : SortChallengeService.createInput(lesson, difficulty);
                if (generated) resolved.put("difficulty", difficulty.value());
                resolved.put("input", input);
                if (SortOrder.supports(lesson)) {
                    String policy = rule == null ? "random" : rule.getSortOrder();
                    resolved.put("sortOrder", SortOrder.resolve(policy, custom));
                }
            }
        }
        var content = new LearnerAssignmentResponse(assignment.getId(), assignment.getClassId(), assignment.getTitle(),
            assignment.getDescription(), ClassroomDeadline.formatCutoff(assignment.getDue(), assignment.getDueTime()), "challenge", assignment.getLessonIds(), List.of(),
            configs, null, null, archivedAt, assignment.getDueTime() != null, null, null, null);
        content.setAssignedStages(assigned);
        content.setParentId(assignment.getParentId());
        if (assignment.getParentId()!=null) content.setParentTitle(assignment.getTitle());
        content.setStatus(assignment.getStatus());
        return content;
    }

    private LearnerAssignmentResponse quiz(QuizResponse quiz, String archivedAt, String parentTitle) {
        var questions = quiz.getQuestions().stream()
                .map(q -> LearnerQuestionResponse.present(q, q.getOptions(), true)).toList();
        var content = new LearnerAssignmentResponse(quiz.getId(), quiz.getClassId(), quiz.getTitle(), quiz.getDescription(),
            ClassroomDeadline.formatCutoff(quiz.getDue(), quiz.getDueTime()), "quiz", List.of(), questions, null, null, null, archivedAt, quiz.getDueTime() != null, null, null, null);
        content.setParentId(quiz.getParentId());
        content.setParentTitle(parentTitle);
        content.setStatus(quiz.getStatus());
        content.setQuestionCount(questions.size());
        content.setDurationMinutes(quiz.getDurationMinutes());
        return content;
    }
}
