package edu.algoventure.service;

import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.domain.game.SortTrace;
import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveAssignmentTemplateRequest;
import edu.algoventure.dto.request.DeliverAssignmentRequest;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.AssignmentTemplateResponse;
import java.util.List;
import java.util.Set;

public interface AssignmentService {
  static boolean supportsCustomGameplay(String lessonId) {
    return "bubble".equals(lessonId) || SortTrace.supports(lessonId) || CollectionTrace.supportsAssignmentConfig(lessonId);
  }

  AssignmentResponse save(String owner, String assignmentId, SaveAssignmentRequest request);
  List<AssignmentTemplateResponse> templates(String instructorId);
  AssignmentTemplateResponse saveTemplate(String instructorId, String assignmentTemplateId, SaveAssignmentTemplateRequest request);
  AssignmentTemplateResponse duplicateTemplate(String instructorId, String assignmentTemplateId);
  void removeTemplate(String instructorId, String assignmentTemplateId);
  AssignmentResponse deliver(String instructorId, String classroomId, DeliverAssignmentRequest request);
  Set<String> deliveredRecipientIds(String instructorId, String classroomId, String templateId);
  void close(String owner, String assignmentId);

  void archive(String owner, String assignmentId);
}
