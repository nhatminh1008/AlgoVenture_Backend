package edu.algoventure.service.impl;

import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Classroom;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.ClassroomRepository;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.CatalogService;
import edu.algoventure.service.ClassroomService;
import edu.algoventure.service.PortalService;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class ClassroomServiceImpl implements ClassroomService {
  private final ClassroomRepository classrooms;
  private final AssignmentRepository assignments;
  private final QuizRepository quizzes;
  private final PortalService portal;
  private final CatalogService catalog;
  private final AuditService auditService;

  public ClassroomResponse save(String owner, String classId, SaveClassroomRequest request) {
    catalog.lessons(request.getTopicId());
    if (classId != null) {
      var existing = classrooms.findFirstByIdAndInstructorId(classId, owner).orElseThrow(ResourceNotFoundException::new);
      if (!existing.getTopicId().equals(request.getTopicId())
          && (assignments.existsByClassId(classId) || quizzes.existsByClassId(classId)))
        throw ApplicationException.validationFailed("Lớp đã có bộ bài nên không thể đổi chủ đề.");
      existing.update(request.getName().trim(), request.getName().trim().toLowerCase(Locale.ROOT),
          request.getDescription().trim(), request.getTopicId(), request.getLevel());
    } else {
      classId = portal.id();
      classrooms.save(new Classroom(classId, owner, request.getName().trim(), request.getName().trim().toLowerCase(Locale.ROOT), request.getDescription().trim(), request.getTopicId(), request.getLevel(), classId.replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT)));
    }
    auditService.log(owner, "classroom.save");
    return portal.ownedClass(classId, owner);
  }
}
