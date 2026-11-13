package edu.algoventure.service.impl;

import edu.algoventure.dto.request.SaveAdminClassroomRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Classroom;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.ClassroomRepository;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.CatalogService;
import edu.algoventure.service.ClassroomService;
import edu.algoventure.service.PortalService;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class ClassroomServiceImpl implements ClassroomService {
  private final ClassroomRepository classrooms;
  private final AccountRepository accounts;
  private final AssignmentRepository assignments;
  private final QuizRepository quizzes;
  private final PortalService portal;
  private final CatalogService catalog;
  private final AuditService auditService;

  @Override
  public ClassroomResponse save(String owner, String classId, SaveClassroomRequest request) {
    if (classId == null) requireActiveInstructor(owner);
    Classroom existing = classId == null ? null : classrooms.findFirstByIdAndInstructorId(classId, owner)
        .orElseThrow(ResourceNotFoundException::new);
    return saveClassroom(owner, owner, existing, request);
  }

  @Override
  public ClassroomResponse saveAsAdmin(String admin, String classId, SaveAdminClassroomRequest request) {
    String instructorId = request.getInstructorId();
    requireActiveInstructor(instructorId);
    Classroom existing = classId == null ? null : classrooms.lockForUpdate(classId).orElseThrow(ResourceNotFoundException::new);
    return saveClassroom(admin, instructorId, existing, request);
  }

  @Override
  public void assignInstructor(String admin, String classId, String instructorId) {
    requireActiveInstructor(instructorId);
    var classroom = classrooms.lockForUpdate(classId).orElseThrow(ResourceNotFoundException::new);
    ensureActive(classroom);
    classroom.assignInstructor(instructorId);
    classrooms.flush();
    auditService.log(admin, "classroom.assign-instructor");
  }

  @Override
  public void archive(String actor, String classId, boolean admin) {
    var classroom = (admin ? classrooms.lockForUpdate(classId) : classrooms.findFirstByIdAndInstructorId(classId, actor))
        .orElseThrow(ResourceNotFoundException::new);
    if (classroom.getArchivedAt() != null) return;
    classroom.archive(OffsetDateTime.now(ZoneOffset.UTC));
    auditService.log(actor, "classroom.archive");
  }

  private ClassroomResponse saveClassroom(String actor, String instructorId, Classroom existing, SaveClassroomRequest request) {
    catalog.lessons(request.getTopicId());
    String name = request.getName().trim();
    String key = name.toLowerCase(Locale.ROOT);
    String description = request.getDescription().trim();
    Classroom classroom;
    if (existing == null) {
      String id = portal.id();
      classroom = classrooms.save(new Classroom(id, instructorId, name, key, description,
          request.getTopicId(), request.getLevel(), id.replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT)));
    } else {
      ensureActive(existing);
      if (!existing.getTopicId().equals(request.getTopicId())
          && (assignments.existsByClassId(existing.getId()) || quizzes.existsByClassId(existing.getId())))
        throw ApplicationException.validationFailed("Lớp đã có bộ bài nên không thể đổi chủ đề.");
      existing.update(name, key, description, request.getTopicId(), request.getLevel());
      existing.assignInstructor(instructorId);
      classroom = existing;
    }
    classrooms.flush();
    auditService.log(actor, "classroom.save");
    return portal.classroom(classroom);
  }

  private void requireActiveInstructor(String id) {
    // A shared account lock permits the audit foreign-key check while serializing role/status changes.
    if (accounts.lockByIdWithRoleAndStatus(id, UserRole.INSTRUCTOR, UserStatus.ACTIVE).isPresent()) return;
    if (!accounts.existsById(id)) throw new ResourceNotFoundException();
    throw ApplicationException.validationFailed("Chọn Instructor đang hoạt động.");
  }

  private void ensureActive(Classroom classroom) {
    if (classroom.getArchivedAt() != null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
  }
}
