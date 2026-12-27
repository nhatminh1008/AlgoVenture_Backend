package edu.algoventure.service;

import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.domain.game.SortOrder;

import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.dto.response.*;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.enums.UserRole;
import edu.algoventure.model.Classroom;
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
                c.getArchivedAt() == null ? null : c.getArchivedAt().toInstant().toString())).toList();
    }

    public List<LearnerAssignmentResponse> assignments(Authentication auth, String classId) {
        var classroom = requireClass(owner(auth), classId);
        String archivedAt = classroom.getArchivedAt() == null ? null : classroom.getArchivedAt().toInstant().toString();
        var result = new ArrayList<LearnerAssignmentResponse>();
        assignments.findAllByClassId(classId).stream().filter(a -> archivedAt != null || a.getArchivedAt() == null)
            .forEach(a -> result.add(withArchive(challenge(portal.assignment(a), null), archivedAt)));
        quizzes.findAllByClassIdInOrderByCreatedAt(List.of(classId)).stream().filter(q -> archivedAt != null || q.getArchivedAt() == null)
            .forEach(q -> result.add(withArchive(quiz(portal.quiz(q)), archivedAt)));
        return List.copyOf(result);
    }

    public Preview assignment(Authentication auth, String id) {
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
            content = challenge(portal.assignment(row), rules);
        } else {
            var row = quizzes.findById(id).orElseThrow(ResourceNotFoundException::new);
            var classroom = requireClass(owner, row.getClassId());
            archivedAt = classroom.getArchivedAt() == null ? null : classroom.getArchivedAt().toInstant().toString();
            if (archivedAt == null && row.getArchivedAt() != null) throw new ResourceNotFoundException();
            content = quiz(portal.quiz(row));
            rules = game.lessonRules();
        }
        return new Preview(withArchive(content, archivedAt), rules);
    }

    private LearnerAssignmentResponse withArchive(LearnerAssignmentResponse row, String archivedAt) {
        if (archivedAt == null) return row;
        return new LearnerAssignmentResponse(row.getId(), row.getClassroomId(), row.getTitle(), row.getDescription(),
            row.getDueAt(), row.getKind(), row.getLessonIds(), row.getQuestions(), row.getLessonConfigs(),
            row.getCompletedLessonIds(), row.getLinkedLevels(), archivedAt, row.isPreciseDeadline(),
            row.getMaxAttempts(), row.getAllowRetake(), row.getStartedLessonStages());
    }

    private LearnerAssignmentResponse challenge(AssignmentResponse assignment, List<LessonRuleResponse> rules) {
        Map<String, Map<String, Object>> configs = new LinkedHashMap<>(assignment.getLessonConfigs());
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
                if (searchOrGraph) {
                    configs.put(lesson, Map.of("difficulty", difficulty.value(), "timeLimitSeconds", limit));
                    continue;
                }
                Object input = custom == null || collection && !CollectionTrace.supportsCustomInput(lesson) ? null : custom.get("input");
                if (input == null)
                    input = collection ? CollectionChallengeService.createInput(difficulty)
                        : SortChallengeService.createInput(lesson, difficulty);
                var resolved = new LinkedHashMap<String, Object>();
                resolved.put("difficulty", difficulty.value());
                resolved.put("timeLimitSeconds", limit);
                resolved.put("input", input);
                if (SortOrder.supports(lesson)) {
                    String policy = rule == null ? "random" : rule.getSortOrder();
                    resolved.put("sortOrder", SortOrder.resolve(policy, custom));
                }
                configs.put(lesson, resolved);
            }
        }
        return new LearnerAssignmentResponse(assignment.getId(), assignment.getClassId(), assignment.getTitle(),
            assignment.getDescription(), ClassroomDeadline.formatCutoff(assignment.getDue(), assignment.getDueTime()), "challenge", assignment.getLessonIds(), List.of(),
            configs, null, null, null, assignment.getDueTime() != null, null, null, null);
    }

    private LearnerAssignmentResponse quiz(QuizResponse quiz) {
        var questions = quiz.getQuestions().stream().map(q -> {
            int correct = -1;
            for (int i = 0; i < q.getOptions().size(); i++)
                if (q.getOptions().get(i).getId().equals(q.getCorrectOptionId())) correct = i;
            return new LearnerQuestionResponse(q.getId(), q.getPrompt(),
                q.getOptions().stream().map(QuizOptionResponse::getText).toList(), q.getPoints(), correct, q.getExplanation());
        }).toList();
        return new LearnerAssignmentResponse(quiz.getId(), quiz.getClassId(), quiz.getTitle(), quiz.getDescription(),
            ClassroomDeadline.formatCutoff(quiz.getDue(), quiz.getDueTime()), "quiz", List.of(), questions, null, null, null, null, quiz.getDueTime() != null, null, null, null);
    }
}
