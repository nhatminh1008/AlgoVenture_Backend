package edu.algoventure.service.impl;

import edu.algoventure.dto.request.AssignmentLessonConfigRequest;
import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Assignment;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.service.AssignmentService;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.PortalService;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class AssignmentServiceImpl implements AssignmentService {
  private final AssignmentRepository assignments;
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
    assignment.archive(java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC));
    auditService.log(owner, "assignment.archive");
  }

  public AssignmentResponse save(String owner, String assignmentId, SaveAssignmentRequest request) {
    var classroom = portal.activeOwnedClassForWrite(request.getClassId(), owner);
    Set<String> lessons = portal.catalog().lessons(classroom.getTopicId());
    if (new HashSet<>(request.getLessonIds()).size() != request.getLessonIds().size() || !lessons.containsAll(request.getLessonIds()))
      throw ApplicationException.validationFailed("Bài học phải thuộc chủ đề của lớp và không trùng nhau.");
    var configs = request.getLessonConfigs() == null ? Map.<String, AssignmentLessonConfigRequest>of() : request.getLessonConfigs();
    if (!request.getLessonIds().containsAll(configs.keySet())
        || !Set.of("bubble", "selection", "insertion", "merge", "quick").containsAll(configs.keySet()))
      throw ApplicationException.validationFailed("Chỉ được cấu hình các bài Sorting đã chọn.");
    if (request.getStatus() == AssignmentStatus.ACTIVE && request.getDue() == null)
      throw ApplicationException.validationFailed("Hãy đặt hạn hoàn thành trước khi giao bài.");
    if (request.getStatus() == AssignmentStatus.CLOSED) throw ApplicationException.validationFailed("Chỉ có thể lưu bản nháp hoặc giao bài.");
    if (assignmentId != null) {
      var entity = assignments.findByIdAndClassId(assignmentId, request.getClassId()).orElseThrow(ResourceNotFoundException::new);
      if (entity.getArchivedAt() != null) throw ApplicationException.resourceConflict("Bài giao đã lưu trữ.");
      if (entity.getStatus() != AssignmentStatus.DRAFT) throw ApplicationException.validationFailed("Chỉ có thể sửa bản nháp.");
      entity.update(request.getTitle().trim(), request.getDescription(), request.getStatus(), request.getDue(),
          portal.encode(request.getLessonIds()), portal.encode(configs));
      assignments.saveAndFlush(entity);
    } else {
      assignmentId = portal.id();
      assignments.saveAndFlush(new Assignment(assignmentId, request.getClassId(), request.getTitle().trim(),
          request.getDescription(), request.getStatus(), request.getDue(), portal.encode(request.getLessonIds()), portal.encode(configs)));
    }
    auditService.log(owner, "assignment.save");
    return portal.assignment(assignments.findById(assignmentId).orElseThrow(ResourceNotFoundException::new));
  }
}
