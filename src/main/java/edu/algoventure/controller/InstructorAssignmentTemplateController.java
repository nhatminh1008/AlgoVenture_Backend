package edu.algoventure.controller;

import edu.algoventure.dto.request.DeliverAssignmentRequest;
import edu.algoventure.dto.request.SaveAssignmentTemplateRequest;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.AssignmentTemplateResponse;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AssignmentService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/instructor")
@RequiredArgsConstructor
public class InstructorAssignmentTemplateController {
    private final AssignmentService assignments;
    private final AccountService accounts;

    // Lấy danh sách bộ thử thách đã đươc tạo của instructor.
    @GetMapping("/assignment-templates")
    public List<AssignmentTemplateResponse> templates(Authentication authentication) {
        return assignments.templates(instructorId(authentication));
    }

    // Instructor tạo bộ thử thách mới.
    @PostMapping("/assignment-templates")
    @ResponseStatus(HttpStatus.CREATED)
    public AssignmentTemplateResponse create(Authentication authentication, @Valid @RequestBody SaveAssignmentTemplateRequest request) {
        return assignments.saveTemplate(instructorId(authentication), null, request);
    }

    // Cập nhật bộ thử thách chưa được giao.
    @PutMapping("/assignment-templates/{assignmentTemplateId}")
    public AssignmentTemplateResponse update(Authentication authentication, @PathVariable String assignmentTemplateId,
        @Valid @RequestBody SaveAssignmentTemplateRequest request) {
        return assignments.saveTemplate(instructorId(authentication), assignmentTemplateId, request);
    }

    // Nhân bản bộ thử thách để có thể chỉnh sửa bản sao.
    @PostMapping("/assignment-templates/{assignmentTemplateId}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    public AssignmentTemplateResponse duplicate(Authentication authentication, @PathVariable String assignmentTemplateId) {
        return assignments.duplicateTemplate(instructorId(authentication), assignmentTemplateId);
    }

    @DeleteMapping("/assignment-templates/{assignmentTemplateId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(Authentication authentication, @PathVariable String assignmentTemplateId) {
        assignments.removeTemplate(instructorId(authentication), assignmentTemplateId);
    }

    @GetMapping("/classes/{classroomId}/assignment-deliveries/{templateId}/recipients")
    public Set<String> deliveredRecipients(Authentication authentication, @PathVariable String classroomId,
        @PathVariable String templateId) {
        return assignments.deliveredRecipientIds(instructorId(authentication), classroomId, templateId);
    }

    // Giao bộ thử thách cho sinh viên được chọn và khóa bộ thử thách gốc khi giao bài thành công.
    @PostMapping("/classes/{classroomId}/assignment-deliveries")
    @ResponseStatus(HttpStatus.CREATED)
    public AssignmentResponse deliver(Authentication authentication, @PathVariable String classroomId,
        @Valid @RequestBody DeliverAssignmentRequest request) {
        return assignments.deliver(instructorId(authentication), classroomId, request);
    }
    // Tra ID giảng viên từ email của tài khoản đang đăng nhập.
    private String instructorId(Authentication authentication) {
        return accounts.byEmail(authentication.getName()).id();
    }
}
