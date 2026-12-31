package edu.algoventure.controller;

import edu.algoventure.dto.response.LearnerAssignmentResponse;
import edu.algoventure.dto.response.LearnerClassResponse;
import edu.algoventure.service.InstructorPreviewService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/game/instructor-preview")
@RequiredArgsConstructor
public class InstructorPreviewController {
    private final InstructorPreviewService previews;

    // Lấy các lớp giảng viên có thể mở trong chế độ xem trước.
    @GetMapping("/classes")
    public ResponseEntity<List<LearnerClassResponse>> classes(Authentication auth) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(previews.classes(auth));
    }

    // Lấy danh sách bài giao để xem trước trong một lớp.
    @GetMapping("/classes/{id}/assignments")
    public ResponseEntity<List<LearnerAssignmentResponse>> assignments(Authentication auth, @PathVariable String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(previews.assignments(auth, id));
    }

    // Lấy chi tiết bài giao để giảng viên xem thử trong game.
    @GetMapping("/assignments/{id}")
    public ResponseEntity<InstructorPreviewService.Preview> assignment(Authentication auth, @PathVariable String id,
            @RequestParam(required=false) String lessonId, @RequestParam(required=false) Integer stage) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(previews.assignment(auth,id,lessonId,stage));
    }
}
