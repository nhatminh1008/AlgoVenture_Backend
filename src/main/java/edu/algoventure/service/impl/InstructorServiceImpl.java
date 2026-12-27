package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.SortOrder;
import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.dto.request.SaveQuizRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;
import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.InstructorStateResponse;
import edu.algoventure.dto.response.StudentResultsResponse;
import edu.algoventure.dto.response.PracticeReportResponse;
import edu.algoventure.dto.response.PracticeReportStudentResponse;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.dto.response.QuizRecipientOption;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.model.Algorithm;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AssignmentService;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.ClassroomService;
import edu.algoventure.service.InstructorService;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.QuizService;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class InstructorServiceImpl implements InstructorService {

    private final PortalService store;
    private final AuditService auditService;
    private final ClassroomService classrooms;
    private final AssignmentService assignments;
    private final QuizService quizzes;

    private final AccountService users;

    private final AccountRepository accounts;
    private final AssignmentRepository assignmentRows;
    private final LearningAttemptRepository learningAttempts;
    private final AlgorithmRepository algorithms;

    public String owner(Authentication a) {
        return users.idByEmail(a.getName());
    }

    public AccountResponse updateMyProfile(Authentication a, UpdatePersonalProfileRequest profile) {
        String id = owner(a);
        var updated = users.updatePersonal(
                id,
                profile.getEmail(),
                profile.getName(),
                profile.getDateOfBirth(),
                profile.getPhone(),
                profile.getAddress());
        auditService.log(id, "instructor.profile.update");
        return updated;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public InstructorStateResponse state(Authentication a) {
        var policies = algorithms.findAllById(SortOrder.lessons()).stream()
            .collect(Collectors.toMap(Algorithm::getId, lesson -> SortOrder.policy(
                LessonConfiguration.from(store.decode(lesson.getConfig(), JsonNode.class)).sortOrder())));
        return store.state(owner(a)).withSortPolicies(policies);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StudentResultsResponse studentResults(Authentication auth, String classId) {
        return store.studentResults(owner(auth), classId);
    }

    @Transactional(readOnly = true)
    public JsonNode curriculum() {
        return store.catalog().algorithmTopics();
    }

    @Transactional(readOnly = true)
    public PracticeReportResponse practice(Authentication a, String id) {
        store.ownedClass(id, owner(a));
        var members = accounts.findClassMembers(id);
        var evidence = learningAttempts.findClassroomPractice(id, null, null).stream()
                .collect(Collectors.groupingBy(LearningAttemptRepository.ClassroomPractice::getUserId));
        var students = new ArrayList<PracticeReportStudentResponse>();
        for (var member : members) {
            int minigames = 0, supplementary = 0, observations = 0, correct = 0;
            for (var row : evidence.getOrDefault(member.getId(), List.of())) {
                minigames += row.getMinigameAttempts();
                supplementary += row.getSupplementaryAttempts();
                observations += row.getObservations();
                correct += row.getCorrectFirstResponses();
            }
            students.add(new PracticeReportStudentResponse(member.getId(), member.getName(), minigames,
                    supplementary, observations, correct));
        }
        return new PracticeReportResponse(students, BubbleTrace.KNOWLEDGE_COMPONENT, "not_available");
    }


    public ClassroomResponse createClass(Authentication a, SaveClassroomRequest v) {
        return classrooms.save(owner(a), null, v);
    }


    public ClassroomResponse updateClass(Authentication a, String id, SaveClassroomRequest v) {
        return classrooms.save(owner(a), id, v);
    }


    @Override
    public void archiveClass(Authentication authentication, String classId) {
        classrooms.archive(owner(authentication), classId);
    }

    @Override
    public void archiveAssignment(Authentication authentication, String assignmentId) {
        String owner = owner(authentication);
        if (assignmentRows.existsById(assignmentId)) assignments.archive(owner, assignmentId);
        else quizzes.remove(owner, assignmentId);
    }

    public AssignmentResponse createAssignment(Authentication a, SaveAssignmentRequest v) {
        return assignments.save(owner(a), null, v);
    }


    public AssignmentResponse updateAssignment(
            Authentication a, String id, SaveAssignmentRequest v) {
        return assignments.save(owner(a), id, v);
    }

    @Override
    public void closeAssignment(Authentication authentication, String assignmentId) {
        String owner = owner(authentication);
        if (assignmentRows.existsById(assignmentId)) assignments.close(owner, assignmentId);
        else quizzes.close(owner, assignmentId);
    }


    public QuizResponse createQuiz(Authentication a, SaveQuizRequest v) {
        return quizzes.save(owner(a), null, v);
    }


    public QuizResponse updateQuiz(Authentication a, String id, SaveQuizRequest v) {
        return quizzes.save(owner(a), id, v);
    }


    @Override
    @Transactional(readOnly = true)
    public List<QuizRecipientOption> quizRecipientOptions(Authentication a, String classId, String quizId) {
        return quizzes.recipientOptions(owner(a), classId, quizId);
    }

    @Override
    public QuizResponse addQuizRecipients(Authentication a, String classId, String quizId, List<String> recipients) {
        return quizzes.addRecipients(owner(a), classId, quizId, recipients);
    }

    public void deleteQuiz(Authentication a, String id) {
        quizzes.remove(owner(a), id);
    }
}
