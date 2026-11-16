package edu.algoventure.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import edu.algoventure.dto.request.AssignmentLessonConfigRequest;
import edu.algoventure.dto.request.DeliverAssignmentRequest;
import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveAssignmentTemplateRequest;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.AssignmentTemplateResponse;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Assignment;
import edu.algoventure.model.AssignmentTemplate;
import edu.algoventure.model.AssignmentTemplateAlgorithm;
import edu.algoventure.model.Enrollment;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.AssignmentTemplateRepository;
import edu.algoventure.repository.EnrollmentRepository;
import edu.algoventure.service.AssignmentService;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.PortalService;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.*;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class AssignmentServiceImpl implements AssignmentService {
  private final AssignmentRepository assignments;
  private final AssignmentTemplateRepository assignmentTemplates;
  private final AlgorithmRepository algorithms;
  private final EnrollmentRepository enrollments;
  private final PortalService portal;
  private final AuditService auditService;

  @Override
  public void close(String owner, String assignmentId) {
    var classroom = portal.ownedAssignmentClassForWrite(assignmentId, owner);
    var assignment = assignments.findByIdAndClassId(assignmentId, classroom.getId()).orElseThrow(ResourceNotFoundException::new);
    if (classroom.getArchivedAt() != null || assignment.getArchivedAt() != null)
      throw ApplicationException.resourceConflict("Lớp hoặc bài giao đã lưu trữ.");
    if (assignment.getStatus() == AssignmentStatus.CLOSED) return;
    if (assignment.getStatus() != AssignmentStatus.ACTIVE) {
      throw ApplicationException.resourceConflict("Chỉ có thể đóng bài đã giao.");
    }
    assignment.close();
    auditService.log(owner, "assignment.close");
  }

  @Override
  public void archive(String owner, String assignmentId) {
    var classroom = portal.ownedAssignmentClassForWrite(assignmentId, owner);
    var assignment = assignments.findByIdAndClassId(assignmentId, classroom.getId()).orElseThrow(ResourceNotFoundException::new);
    if (assignment.getArchivedAt() != null) return;
        assignment.archive(OffsetDateTime.now(ZoneOffset.UTC));
    auditService.log(owner, "assignment.archive");
  }

  public AssignmentResponse save(String owner, String assignmentId, SaveAssignmentRequest request) {
    portal.activeOwnedClassForWrite(request.getClassId(), owner);
    var configs = validateAlgorithms(request.getLessonIds(), request.getLessonConfigs());
    if (request.getStatus() == AssignmentStatus.ACTIVE && request.getDue() == null)
      throw ApplicationException.validationFailed("Hãy đặt hạn hoàn thành trước khi giao bài.");
    if (request.getStatus() == AssignmentStatus.CLOSED) throw ApplicationException.validationFailed("Chỉ có thể lưu bản nháp hoặc giao bài.");
    var recipientUserIds = request.getStatus() == AssignmentStatus.ACTIVE ? enrolledUserIds(request.getClassId()) : List.<String>of();
    if (assignmentId != null) {
      var assignment = assignments.findByIdAndClassId(assignmentId, request.getClassId()).orElseThrow(ResourceNotFoundException::new);
      if (assignment.getArchivedAt() != null) throw ApplicationException.resourceConflict("Bài giao đã lưu trữ.");
      if (assignment.getStatus() != AssignmentStatus.DRAFT) throw ApplicationException.validationFailed("Chỉ có thể sửa bản nháp.");
      var template = ownedTemplate(owner, assignment.getAssignmentTemplate().getId());
      updateTemplate(template, request.getTitle(), request.getDescription(), request.getLessonIds(), configs);
      if (request.getStatus() == AssignmentStatus.ACTIVE) template.lock(OffsetDateTime.now(ZoneOffset.UTC));
      assignment.updateDraft(request.getStatus(), request.getDue(), recipientUserIds);
      auditService.log(owner, "assignment.save");
      return portal.assignment(assignment);
    }
    var template = assignmentTemplates.save(new AssignmentTemplate(portal.id(), owner, request.getTitle().trim(),
        request.getDescription(), portal.encode(request.getLessonIds()), portal.encode(configs)));
    if (request.getStatus() == AssignmentStatus.ACTIVE) template.lock(OffsetDateTime.now(ZoneOffset.UTC));
    var assignment = assignments.save(new Assignment(portal.id(), request.getClassId(), template, request.getStatus(),
        request.getDue(), recipientUserIds, null));
    auditService.log(owner, "assignment.save");
    return portal.assignment(assignment);
  }

  @Override
  @Transactional(readOnly = true)
  public List<AssignmentTemplateResponse> templates(String instructorId) {
    return assignmentTemplates.findAllByInstructorIdOrderByTitleAscIdAsc(instructorId).stream()
        .map(this::templateResponse).toList();
  }

  @Override
  public AssignmentTemplateResponse saveTemplate(String instructorId, String assignmentTemplateId, SaveAssignmentTemplateRequest request) {
    var configs = validateAlgorithms(request.algorithmIds(), request.algorithmConfigs());
    if (assignmentTemplateId == null) {
      return templateResponse(assignmentTemplates.save(new AssignmentTemplate(portal.id(), instructorId, request.title().trim(),
          request.description(), portal.encode(request.algorithmIds()), portal.encode(configs))));
    }
    var template = ownedTemplate(instructorId, assignmentTemplateId);
    updateTemplate(template, request.title(), request.description(), request.algorithmIds(), configs);
    return templateResponse(template);
  }

  @Override
  public AssignmentTemplateResponse duplicateTemplate(String instructorId, String assignmentTemplateId) {
    var source = ownedTemplate(instructorId, assignmentTemplateId);
    return templateResponse(assignmentTemplates.save(new AssignmentTemplate(portal.id(), instructorId, source.getTitle(),
        source.getDescription(), source.getLessonIds(), source.getLessonConfigs())));
  }

  @Override
  public AssignmentResponse deliver(String instructorId, String classroomId, DeliverAssignmentRequest request) {
    var classroom = portal.ownedClassForWrite(classroomId, instructorId);
    var template = ownedTemplate(instructorId, request.assignmentTemplateId());
    var recipientUserIds = new HashSet<>(request.recipientUserIds());
    var existing = assignments.findByDeliveryRequestId(request.deliveryRequestId());
    if (existing.isPresent()) {
      var assignment = existing.get();
      if (!classroomId.equals(assignment.getClassId()) || !template.getId().equals(assignment.getAssignmentTemplate().getId())
          || !request.due().equals(assignment.getDue()) || !recipientUserIds.equals(assignment.getRecipientUserIds())) {
        throw ApplicationException.resourceConflict("Mã giao bài đã được dùng với thông tin khác.");
      }
      return portal.assignment(assignment);
    }
    if (classroom.getArchivedAt() != null)
      throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
    if (request.due().isBefore(LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))))
      throw ApplicationException.validationFailed("Hạn hoàn thành không thể ở quá khứ.");
    if (recipientUserIds.isEmpty() || recipientUserIds.size() != request.recipientUserIds().size()
        || !new HashSet<>(enrolledUserIds(classroomId)).containsAll(recipientUserIds)) {
      throw ApplicationException.validationFailed("Hãy chọn sinh viên hiện thuộc lớp để giao bài.");
    }
    if (template.getAlgorithms().isEmpty())
      throw ApplicationException.validationFailed("Bộ thử thách cần có ít nhất một thuật toán.");
    var lessonIds = template.getAlgorithms().stream().map(AssignmentTemplateAlgorithm::getAlgorithmId).toList();
    var published = new HashSet<String>();
    algorithms.lockForDelivery(lessonIds).stream()
        .filter(lesson -> lesson.getStatus() == AlgorithmStatus.PUBLISHED)
        .forEach(lesson -> published.add(lesson.getId()));
    var unavailable = lessonIds.stream().filter(id -> !published.contains(id)).toList();
    if (!unavailable.isEmpty()) {
      throw ApplicationException.validationFailed("Không thể giao bộ thử thách. Bài chưa công bố hoặc đã ngừng công bố: "
          + String.join(", ", unavailable));
    }
    template.lock(OffsetDateTime.now(ZoneOffset.UTC));
    var assignment = assignments.saveAndFlush(new Assignment(portal.id(), classroomId, template, AssignmentStatus.ACTIVE,
        request.due(), recipientUserIds, request.deliveryRequestId()));
    auditService.log(instructorId, "assignment.deliver");
    return portal.assignment(assignment);
  }

  private List<String> enrolledUserIds(String classroomId) {
    return enrollments.findLearnerEnrollmentsByClassIdIn(List.of(classroomId)).stream().map(Enrollment::getUserId).toList();
  }

  private AssignmentTemplate ownedTemplate(String instructorId, String assignmentTemplateId) {
    return assignmentTemplates.findByIdAndInstructorId(assignmentTemplateId, instructorId).orElseThrow(ResourceNotFoundException::new);
  }

  private void updateTemplate(AssignmentTemplate template, String title, String description,
      List<String> algorithmIds, Map<String, AssignmentLessonConfigRequest> configs) {
    if (template.getLockedAt() != null)
      throw ApplicationException.resourceConflict("Bộ thử thách đã được giao. Hãy nhân bản để chỉnh sửa.");
    template.update(title.trim(), description, portal.encode(algorithmIds), portal.encode(configs));
  }

  private AssignmentTemplateResponse templateResponse(AssignmentTemplate template) {
    return new AssignmentTemplateResponse(template.getId(), template.getTitle(), template.getDescription(),
        template.getLockedAt() != null, portal.decode(template.getLessonIds(), new TypeReference<>() {}),
        portal.decode(template.getLessonConfigs(), new TypeReference<>() {}));
  }

  private Map<String, AssignmentLessonConfigRequest> validateAlgorithms(List<String> algorithmIds,
      Map<String, AssignmentLessonConfigRequest> requestedConfigs) {
    Set<String> lessons = new HashSet<>();
    portal.catalog().algorithmTopics().forEach(topic -> topic.path("lessons")
        .forEach(lesson -> lessons.add(lesson.get(0).asText())));
    if (new HashSet<>(algorithmIds).size() != algorithmIds.size() || !lessons.containsAll(algorithmIds))
      throw ApplicationException.validationFailed("Hãy chọn các bài học hiện hành, không trùng nhau.");
    var configs = requestedConfigs == null ? Map.<String, AssignmentLessonConfigRequest>of() : requestedConfigs;
    if (!algorithmIds.containsAll(configs.keySet())) {
      throw ApplicationException.validationFailed("Chỉ được cấu hình các bài đã chọn.");
    }
    if (configs.entrySet().stream().anyMatch(entry -> entry.getValue().getInput() != null
        && !AssignmentService.supportsCustomGameplay(entry.getKey()))) {
      throw ApplicationException.validationFailed("Dữ liệu ban đầu dạng dãy số chỉ hỗ trợ cho bài sắp xếp và Stack.");
    }
    return configs;
  }
}
