package edu.algoventure.controller;

import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.InstructorStateResponse;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.response.PracticeReportResponse;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.dto.response.MaterialResponse;

import java.util.List;

import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.dto.request.SaveQuizRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;

import edu.algoventure.service.InstructorService;
import jakarta.validation.Valid;

import java.io.IOException;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/instructor")
@RequiredArgsConstructor
public class InstructorController {

    private final InstructorService instructorService;

    @PutMapping("/me/profile")
    public ResponseEntity<AccountResponse> updateMyProfile(Authentication authentication,
                                                           @Valid @RequestBody UpdatePersonalProfileRequest profile) {
        return ResponseEntity.ok(instructorService.updateMyProfile(authentication, profile));
    }

    @GetMapping("/state")
    public ResponseEntity<InstructorStateResponse> getInstructorState(Authentication authentication) {
        return ResponseEntity.ok(instructorService.state(authentication));
    }

    @GetMapping("/curriculum")
    public ResponseEntity<JsonNode> getCurriculum() {
        return ResponseEntity.ok(instructorService.curriculum());
    }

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

    @DeleteMapping("/classes/{classId}")
    public ResponseEntity<Void> archiveClass(Authentication authentication, @PathVariable String classId) {
        instructorService.archiveClass(authentication, classId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/assignments/{assignmentId}")
    public ResponseEntity<Void> archiveAssignment(Authentication authentication, @PathVariable String assignmentId) {
        instructorService.archiveAssignment(authentication, assignmentId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/assignments")
    public ResponseEntity<AssignmentResponse> createAssignment(Authentication authentication,
                                                               @Valid @RequestBody SaveAssignmentRequest assignment) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(instructorService.createAssignment(authentication, assignment));
    }

    @PutMapping("/assignments/{assignmentId}")
    public ResponseEntity<AssignmentResponse> updateAssignment(Authentication authentication,
                                                               @PathVariable String assignmentId,
                                                               @Valid @RequestBody SaveAssignmentRequest assignment) {
        return ResponseEntity.ok(instructorService.updateAssignment(authentication, assignmentId, assignment));
    }

    @PostMapping("/assignments/{assignmentId}/close")
    public ResponseEntity<Void> closeAssignment(Authentication authentication, @PathVariable String assignmentId) {
        instructorService.closeAssignment(authentication, assignmentId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/quizzes")
    public ResponseEntity<QuizResponse> createQuiz(Authentication authentication,
                                                   @Valid @RequestBody SaveQuizRequest quiz) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(instructorService.createQuiz(authentication, quiz));
    }

    @PutMapping("/quizzes/{quizId}")
    public ResponseEntity<QuizResponse> updateQuiz(Authentication authentication,
                                                   @PathVariable String quizId,
                                                   @Valid @RequestBody SaveQuizRequest quiz) {
        return ResponseEntity.ok(instructorService.updateQuiz(authentication, quizId, quiz));
    }

    @DeleteMapping("/quizzes/{quizId}")
    public ResponseEntity<Void> deleteQuiz(Authentication authentication,
                                           @PathVariable String quizId) {
        instructorService.deleteQuiz(authentication, quizId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/classes/{classId}/materials")
    public ResponseEntity<List<MaterialResponse>> getMaterials(Authentication authentication,
                                                               @PathVariable String classId) {
        return ResponseEntity.ok(instructorService.materials(authentication, classId));
    }

    @PostMapping("/classes/{classId}/materials")
    public ResponseEntity<MaterialResponse> uploadMaterial(Authentication authentication,
                                                           @PathVariable String classId,
                                                           @RequestParam MultipartFile file,
                                                           @RequestParam String title,
                                                           @RequestParam(defaultValue = "") String description)
            throws IOException {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(instructorService.upload(authentication, classId, file, title, description));
    }

    @GetMapping("/classes/{classId}/materials/{materialId}/download")
    public ResponseEntity<byte[]> downloadMaterial(Authentication authentication,
                                                   @PathVariable String classId,
                                                   @PathVariable String materialId) {
        return instructorService.download(authentication, classId, materialId);
    }

    @DeleteMapping("/classes/{classId}/materials/{materialId}")
    public ResponseEntity<Void> deleteMaterial(Authentication authentication,
                                               @PathVariable String classId,
                                               @PathVariable String materialId) {
        instructorService.deleteMaterial(authentication, classId, materialId);
        return ResponseEntity.noContent().build();
    }
}
