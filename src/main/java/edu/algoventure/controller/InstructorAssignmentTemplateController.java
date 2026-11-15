package edu.algoventure.controller;

import edu.algoventure.dto.request.DeliverAssignmentRequest;
import edu.algoventure.dto.request.SaveAssignmentTemplateRequest;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.AssignmentTemplateResponse;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AssignmentService;
import jakarta.validation.Valid;
import java.util.List;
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

    @GetMapping("/assignment-templates")
    public List<AssignmentTemplateResponse> templates(Authentication authentication) {
        return assignments.templates(instructorId(authentication));
    }

    @PostMapping("/assignment-templates")
    @ResponseStatus(HttpStatus.CREATED)
    public AssignmentTemplateResponse create(Authentication authentication, @Valid @RequestBody SaveAssignmentTemplateRequest request) {
        return assignments.saveTemplate(instructorId(authentication), null, request);
    }

    @PutMapping("/assignment-templates/{assignmentTemplateId}")
    public AssignmentTemplateResponse update(Authentication authentication, @PathVariable String assignmentTemplateId,
        @Valid @RequestBody SaveAssignmentTemplateRequest request) {
        return assignments.saveTemplate(instructorId(authentication), assignmentTemplateId, request);
    }

    @PostMapping("/assignment-templates/{assignmentTemplateId}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    public AssignmentTemplateResponse duplicate(Authentication authentication, @PathVariable String assignmentTemplateId) {
        return assignments.duplicateTemplate(instructorId(authentication), assignmentTemplateId);
    }

    @PostMapping("/classes/{classroomId}/assignment-deliveries")
    @ResponseStatus(HttpStatus.CREATED)
    public AssignmentResponse deliver(Authentication authentication, @PathVariable String classroomId,
        @Valid @RequestBody DeliverAssignmentRequest request) {
        return assignments.deliver(instructorId(authentication), classroomId, request);
    }

    private String instructorId(Authentication authentication) {
        return accounts.byEmail(authentication.getName()).id();
    }
}
