package edu.algoventure.controller;

import edu.algoventure.service.InstructorService;
import jakarta.validation.Valid;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import static edu.algoventure.dto.PortalDtos.*;
import static edu.algoventure.dto.AdminDtos.PersonalProfile;

@RestController
@RequestMapping("/api/instructor")
@RequiredArgsConstructor
public class InstructorController {

    private final InstructorService instructorService;

    @PutMapping("/me/profile")
    public ResponseEntity<?> updateMyProfile(Authentication authentication,
                                             @Valid @RequestBody PersonalProfile profile) {
        return ResponseEntity.ok(instructorService.updateMyProfile(authentication, profile));
    }

    @GetMapping("/state")
    public ResponseEntity<?> getInstructorState(Authentication authentication) {
        return ResponseEntity.ok(instructorService.state(authentication));
    }

    @GetMapping("/curriculum")
    public ResponseEntity<?> getCurriculum() {
        return ResponseEntity.ok(instructorService.curriculum());
    }

    @GetMapping("/classes/{classId}/practice")
    public ResponseEntity<?> getPracticeReport(Authentication authentication,
                                               @PathVariable String classId) {
        return ResponseEntity.ok(instructorService.practice(authentication, classId));
    }

    @PostMapping("/classes")
    public ResponseEntity<?> createClass(Authentication authentication,
                                         @Valid @RequestBody Classroom classroom) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(instructorService.createClass(authentication, classroom));
    }

    @PutMapping("/classes/{classId}")
    public ResponseEntity<?> updateClass(Authentication authentication,
                                         @PathVariable String classId,
                                         @Valid @RequestBody Classroom classroom) {
        return ResponseEntity.ok(instructorService.updateClass(authentication, classId, classroom));
    }

    @PostMapping("/assignments")
    public ResponseEntity<?> createAssignment(Authentication authentication,
                                              @Valid @RequestBody Assignment assignment) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(instructorService.createAssignment(authentication, assignment));
    }

    @PutMapping("/assignments/{assignmentId}")
    public ResponseEntity<?> updateAssignment(Authentication authentication,
                                              @PathVariable String assignmentId,
                                              @Valid @RequestBody Assignment assignment) {
        return ResponseEntity.ok(instructorService.updateAssignment(authentication, assignmentId, assignment));
    }

    @PostMapping("/quizzes")
    public ResponseEntity<?> createQuiz(Authentication authentication,
                                        @Valid @RequestBody Quiz quiz) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(instructorService.createQuiz(authentication, quiz));
    }

    @PutMapping("/quizzes/{quizId}")
    public ResponseEntity<?> updateQuiz(Authentication authentication,
                                        @PathVariable String quizId,
                                        @Valid @RequestBody Quiz quiz) {
        return ResponseEntity.ok(instructorService.updateQuiz(authentication, quizId, quiz));
    }

    @DeleteMapping("/quizzes/{quizId}")
    public ResponseEntity<Void> deleteQuiz(Authentication authentication,
                                           @PathVariable String quizId) {
        instructorService.deleteQuiz(authentication, quizId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/classes/{classId}/materials")
    public ResponseEntity<?> getMaterials(Authentication authentication,
                                          @PathVariable String classId) {
        return ResponseEntity.ok(instructorService.materials(authentication, classId));
    }

    @PostMapping("/classes/{classId}/materials")
    public ResponseEntity<?> uploadMaterial(Authentication authentication,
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
