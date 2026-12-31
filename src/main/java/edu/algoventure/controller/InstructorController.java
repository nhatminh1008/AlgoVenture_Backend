package edu.algoventure.controller;

import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.InstructorStateResponse;
import edu.algoventure.dto.response.StudentResultsResponse;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.response.PracticeReportResponse;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.dto.response.QuizRecipientOption;
import edu.algoventure.dto.request.AddQuizRecipientsRequest;
import java.util.List;

import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.dto.request.SaveQuizRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;

import edu.algoventure.service.InstructorService;
import edu.algoventure.service.ClassroomJoinCodeService;
import org.springframework.http.CacheControl;
import edu.algoventure.service.impl.InstructorProgressService;
import edu.algoventure.dto.response.InstructorProgressResponse.*;
import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/instructor")
@RequiredArgsConstructor
public class InstructorController {

    private final InstructorService instructorService;
    private final ClassroomJoinCodeService joinCodes;
    private final InstructorProgressService progress;

    @GetMapping("/classes/{classId}/students/{enrollmentId}/progress")
    public StudentReport getStudentProgress(Authentication authentication, @PathVariable String classId,
            @PathVariable String enrollmentId, @RequestParam(required = false) String quizId) {
        return progress.student(authentication, classId, enrollmentId, quizId);
    }

    @GetMapping("/classes/{classId}/students/{enrollmentId}/assignments/{assignmentId}")
    public AssignmentDetail getStudentAssignment(Authentication authentication, @PathVariable String classId,
                                                  @PathVariable String enrollmentId, @PathVariable String assignmentId) {
        return progress.assignment(authentication, classId, enrollmentId, assignmentId);
    }

    @GetMapping("/classes/{classId}/students/{enrollmentId}/assignments/{assignmentId}/lessons/{lessonId}/attempts")
    public PracticeHistory getPracticeHistory(Authentication authentication, @PathVariable String classId,
            @PathVariable String enrollmentId, @PathVariable String assignmentId, @PathVariable String lessonId,
            @RequestParam(defaultValue = "0") int page) {
        return progress.practiceHistory(authentication, classId, enrollmentId, assignmentId, lessonId, page);
    }

    @GetMapping("/classes/{classId}/students/{enrollmentId}/assignments/{assignmentId}/lessons/{lessonId}/attempts/{attemptId}")
    public PracticeAttemptDetail getPracticeAttempt(Authentication authentication, @PathVariable String classId,
            @PathVariable String enrollmentId, @PathVariable String assignmentId, @PathVariable String lessonId,
            @PathVariable String attemptId, @RequestParam(defaultValue = "0") int page) {
        return progress.practiceAttempt(authentication, classId, enrollmentId, assignmentId, lessonId, attemptId, page);
    }

    @GetMapping("/classes/{classId}/assignments/{assignmentId}/results")
    public ResultPage<AssignmentStudent> getAssignmentResults(Authentication authentication, @PathVariable String classId,
            @PathVariable String assignmentId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "") String q) {
        return progress.assignmentResults(authentication, classId, assignmentId, page, q);
    }

    @GetMapping("/classes/{classId}/assignments/{assignmentId}/results/statistics")
    public PracticeStatistics getPracticeStatistics(Authentication authentication, @PathVariable String classId,
            @PathVariable String assignmentId) {
        return progress.practiceStatistics(authentication, classId, assignmentId);
    }

    @GetMapping("/classes/{classId}/quizzes/{quizId}/results")
    public ResultPage<QuizStudent> getQuizResults(Authentication authentication, @PathVariable String classId,
            @PathVariable String quizId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "") String q) {
        return progress.quizResults(authentication, classId, quizId, page, q);
    }

    @GetMapping("/classes/{classId}/quizzes/{quizId}/results/questions")
    public QuizQuestionReport getQuizQuestionResults(Authentication authentication, @PathVariable String classId,
                                                      @PathVariable String quizId) {
        return progress.quizQuestions(authentication, classId, quizId);
    }

    @GetMapping("/classes/{classId}/students/{enrollmentId}/quizzes/{quizId}")
    public QuizHistory getStudentQuiz(Authentication authentication, @PathVariable String classId,
                                      @PathVariable String enrollmentId, @PathVariable String quizId,
                                      @RequestParam(defaultValue = "0") int page) {
        return progress.quizHistory(authentication, classId, enrollmentId, quizId, page);
    }

    @GetMapping("/classes/{classId}/students/{enrollmentId}/quizzes/{quizId}/attempts/{attemptId}")
    public AttemptDetail getStudentAttempt(Authentication authentication, @PathVariable String classId,
                                           @PathVariable String enrollmentId, @PathVariable String quizId,
                                           @PathVariable String attemptId) {
        return progress.attempt(authentication, classId, enrollmentId, quizId, attemptId);
    }

    @PutMapping("/me/profile")
    public ResponseEntity<AccountResponse> updateMyProfile(Authentication authentication,
                                                           @Valid @RequestBody UpdatePersonalProfileRequest profile) {
        return ResponseEntity.ok(instructorService.updateMyProfile(authentication, profile));
    }

    // Lấy dữ liệu tổng quan cho trang giảng viên.
    @GetMapping("/state")
    public ResponseEntity<InstructorStateResponse> getInstructorState(Authentication authentication) {
        return ResponseEntity.ok(instructorService.state(authentication));
    }

    @GetMapping("/student-results")
    public ResponseEntity<StudentResultsResponse> getStudentResults(Authentication authentication,
            @RequestParam(required = false) String classId) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(instructorService.studentResults(authentication, classId));
    }

    // Lấy chương trình học dùng khi soạn bài.
    @GetMapping("/curriculum")
    public ResponseEntity<JsonNode> getCurriculum() {
        return ResponseEntity.ok(instructorService.curriculum());
    }

    // Lấy báo cáo luyện tập của một lớp.
    @GetMapping("/classes/{classId}/practice")
    public ResponseEntity<PracticeReportResponse> getPracticeReport(Authentication authentication,
                                                                    @PathVariable String classId) {
        return ResponseEntity.ok(instructorService.practice(authentication, classId));
    }

    @PostMapping("/classes")
    public ResponseEntity<ClassroomResponse> createClass(Authentication authentication,
                                                         @Valid @RequestBody SaveClassroomRequest classroom) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(instructorService.createClass(authentication, classroom));
    }

    @PutMapping("/classes/{classId}")
    public ResponseEntity<ClassroomResponse> updateClass(Authentication authentication,
                                                         @PathVariable String classId,
                                                         @Valid @RequestBody SaveClassroomRequest classroom) {
        return ResponseEntity.ok(instructorService.updateClass(authentication, classId, classroom));
    }

    @GetMapping("/classes/{classId}/join-code")
    public ResponseEntity<ClassroomJoinCodeService.Status> joinCode(Authentication authentication,
                                                                   @PathVariable String classId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(joinCodes.status(instructorService.owner(authentication), classId));
    }

    @PostMapping("/classes/{classId}/join-code")
    public ResponseEntity<ClassroomJoinCodeService.Status> issueJoinCode(Authentication authentication,
                                                                        @PathVariable String classId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(joinCodes.issue(instructorService.owner(authentication), classId));
    }

    // Đưa lớp học vào trạng thái lưu trữ.
    @DeleteMapping("/classes/{classId}")
    public ResponseEntity<Void> archiveClass(Authentication authentication, @PathVariable String classId) {
        instructorService.archiveClass(authentication, classId);
        return ResponseEntity.noContent().build();
    }

    // Lưu trữ một bài giao.
    @DeleteMapping("/assignments/{assignmentId}")
    public ResponseEntity<Void> archiveAssignment(Authentication authentication, @PathVariable String assignmentId) {
        instructorService.archiveAssignment(authentication, assignmentId);
        return ResponseEntity.noContent().build();
    }

    // Tạo bài thử thách cho lớp dưới dạng nháp hoặc giao ngay.
    @PostMapping("/assignments")
    public ResponseEntity<AssignmentResponse> createAssignment(Authentication authentication,
                                                               @Valid @RequestBody SaveAssignmentRequest assignment) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(instructorService.createAssignment(authentication, assignment));
    }

    // Cập nhật bài thử thách còn ở trạng thái nháp.
    @PutMapping("/assignments/{assignmentId}")
    public ResponseEntity<AssignmentResponse> updateAssignment(Authentication authentication,
                                                               @PathVariable String assignmentId,
                                                               @Valid @RequestBody SaveAssignmentRequest assignment) {
        return ResponseEntity.ok(instructorService.updateAssignment(authentication, assignmentId, assignment));
    }

    // Đóng bài thử thách hoặc bài trắc nghiệm đã giao.
    @PostMapping("/quizzes")
    public ResponseEntity<QuizResponse> createQuiz(Authentication authentication,
                                                   @Valid @RequestBody SaveQuizRequest quiz) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(instructorService.createQuiz(authentication, quiz));
    }

    // Cập nhật bài trắc nghiệm theo ID.
    @PutMapping("/quizzes/{quizId}")
    public ResponseEntity<QuizResponse> updateQuiz(Authentication authentication,
                                                   @PathVariable String quizId,
                                                   @Valid @RequestBody SaveQuizRequest quiz) {
        return ResponseEntity.ok(instructorService.updateQuiz(authentication, quizId, quiz));
    }

    @GetMapping("/classes/{classId}/quizzes/{quizId}/recipients")
    public List<QuizRecipientOption> quizRecipientOptions(Authentication authentication,
            @PathVariable String classId, @PathVariable String quizId) {
        return instructorService.quizRecipientOptions(authentication, classId, quizId);
    }

    @PostMapping("/classes/{classId}/quizzes/{quizId}/recipients")
    public QuizResponse addQuizRecipients(Authentication authentication, @PathVariable String classId,
            @PathVariable String quizId, @Valid @RequestBody AddQuizRecipientsRequest request) {
        return instructorService.addQuizRecipients(authentication, classId, quizId, request.recipientUserIds());
    }

    // Xóa bài trắc nghiệm theo ID.
    @DeleteMapping("/quizzes/{quizId}")
    public ResponseEntity<Void> deleteQuiz(Authentication authentication,
                                           @PathVariable String quizId) {
        instructorService.deleteQuiz(authentication, quizId);
        return ResponseEntity.noContent().build();
    }
}
