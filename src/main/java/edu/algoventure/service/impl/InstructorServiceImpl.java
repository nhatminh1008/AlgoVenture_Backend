package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.dto.request.SaveQuizRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;
import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.InstructorStateResponse;
import edu.algoventure.dto.response.MaterialResponse;
import edu.algoventure.dto.response.PracticeReportResponse;
import edu.algoventure.dto.response.PracticeReportStudentResponse;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Account;
import edu.algoventure.model.LearningAttempt;
import edu.algoventure.model.LearningAttemptId;
import edu.algoventure.model.LearningInteraction;
import edu.algoventure.model.Material;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.repository.LearningInteractionRepository;
import edu.algoventure.repository.MaterialRepository;
import edu.algoventure.repository.QuizMaterialRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AssignmentService;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.ClassroomService;
import edu.algoventure.service.InstructorService;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.QuizService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.List;
import java.util.stream.Collectors;
import java.time.OffsetDateTime;

import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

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
    private final MaterialRepository materials;

    private final AccountRepository accounts;
    private final AssignmentRepository assignmentRows;
    private final LearningAttemptRepository learningAttempts;
    private final LearningInteractionRepository learningInteractions;
    private final QuizMaterialRepository quizMaterials;

    public String owner(Authentication a) {
        return users.byEmail(a.getName()).id();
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

    @Transactional(readOnly = true)
    public InstructorStateResponse state(Authentication a) {
        return store.state(owner(a));
    }

    @Transactional(readOnly = true)
    public JsonNode curriculum() {
        return store.catalog().algorithmTopics();
    }

    @Transactional(readOnly = true)
    public PracticeReportResponse practice(Authentication a, String id) {
        store.ownedClass(id, owner(a));
        var assignmentIds = assignmentRows.findAllByClassId(id).stream()
                .map(assignment -> assignment.getId()).collect(Collectors.toSet());
        var members = accounts.findClassMembers(id);
        var userIds = members.stream().map(Account::getId).toList();
        var attemptsByUser = learningAttempts.findAllByUserIdInOrderByReceivedAt(userIds).stream()
                .collect(Collectors.groupingBy(LearningAttempt::getUserId));
        var movesByAttempt = learningInteractions.findAllByUserIdInAndKind(userIds, "move").stream()
                .collect(Collectors.groupingBy(event -> new LearningAttemptId(event.getUserId(), event.getClientAttemptId())));
        var students = new ArrayList<PracticeReportStudentResponse>();
        for (var member : members) {
            int minigames = 0, supplementary = 0, observations = 0, correct = 0;
            var attempts = attemptsByUser.getOrDefault(member.getId(), List.of());
            for (var attempt : attempts) {
                var metadata = (Map<?, ?>) store.decode(attempt.getMetadata());
                // Only evidence explicitly attached to this class; free practice remains private here.
                if (!"classroom".equals(metadata.get("source")) || !assignmentIds.contains(metadata.get("assignmentId")))
                    continue;
                if ("supplementary".equals(metadata.get("activity"))) supplementary++;
                else minigames++;
                if (!"bubble-v1".equals(metadata.get("engineVersion"))) continue;
                var attemptId = new LearningAttemptId(attempt.getUserId(), attempt.getClientAttemptId());
                for (LearningInteraction row : movesByAttempt.getOrDefault(attemptId, List.of())) {
                    var evaluation = (Map<?, ?>) store.decode(row.getEvaluation());
                    if (Boolean.TRUE.equals(evaluation.get("firstResponse"))) {
                        observations++;
                        if (Boolean.TRUE.equals(evaluation.get("correct"))) correct++;
                    }
                }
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
        else quizzes.archive(owner, assignmentId);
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


    public void deleteQuiz(Authentication a, String id) {
        quizzes.remove(owner(a), id);
    }

    private MaterialResponse material(String id, String classId, String title, String description,
                                      String filename, long size, String type, OffsetDateTime uploadedAt) {
        return new MaterialResponse(id, classId, title, description, filename, size, type, uploadedAt.toInstant().toString());
    }

    @Transactional(readOnly = true)
    public List<MaterialResponse> materials(Authentication a, String cid) {
        store.ownedClass(cid, owner(a));
        return materials.findAllByClassIdOrderByUploadedAtDesc(cid).stream()
                .map(row -> material(row.getId(), row.getClassId(), row.getTitle(), row.getDescription(),
                        row.getFilename(), row.getSize(), row.getType(), row.getUploadedAt())).toList();
    }

    public static final Map<String, String> TYPES =
            Map.of(
                    "pdf",
                    "application/pdf",
                    "txt",
                    "text/plain",
                    "docx",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "pptx",
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation");


    public MaterialResponse upload(
            Authentication a,
            String cid,
            MultipartFile file,
            String title,
            String description)
            throws IOException {
        String owner = owner(a);
        store.activeOwnedClassForWrite(cid, owner);
        String filename = Objects.toString(file.getOriginalFilename(), "").replace('\\', '/');
        filename = filename.substring(filename.lastIndexOf('/') + 1);
        String extension = filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (!TYPES.containsKey(extension)
                || file.isEmpty()
                || file.getSize() > 10 * 1024 * 1024
                || filename.length() > 255
                || filename.chars().anyMatch(Character::isISOControl))
            throw ApplicationException.validationFailed("Tệp không hợp lệ. Hỗ trợ PDF, DOCX, PPTX, TXT tối đa 10 MB.");
        if (title.isBlank() || title.trim().length() > 120 || description.length() > 500)
            throw ApplicationException.validationFailed("Tên tài liệu tối đa 120 ký tự, mô tả tối đa 500 ký tự.");
        String id = store.id();
        var saved = materials.saveAndFlush(new Material(
                id, cid, title.trim(), description.trim(), filename, file.getSize(), TYPES.get(extension), file.getBytes()));
        auditService.log(owner, "material.upload");
        return material(saved.getId(), saved.getClassId(), saved.getTitle(), saved.getDescription(),
                saved.getFilename(), saved.getSize(), saved.getType(), saved.getUploadedAt());
    }

    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> download(
            Authentication a, String cid, String id) {
        store.ownedClass(cid, owner(a));
        var material = materials.findByIdAndClassId(id, cid).orElseThrow(ResourceNotFoundException::new);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(material.getFilename(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(material.getContent());
    }


    public void deleteMaterial(Authentication a, String cid, String id) {
        String owner = owner(a);
        store.activeOwnedClassForWrite(cid, owner);
        if (quizMaterials.existsByMaterialId(id))
            throw ApplicationException.validationFailed("Tài liệu đang được sử dụng bởi bộ câu hỏi.");
        materials.delete(materials.findByIdAndClassId(id, cid).orElseThrow(ResourceNotFoundException::new));
        materials.flush();
        auditService.log(owner, "material.delete");
    }
}
