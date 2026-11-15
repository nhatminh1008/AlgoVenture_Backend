package edu.algoventure.service;

import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.domain.game.SortTrace;
import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.response.AssignmentResponse;

public interface AssignmentService {
    static boolean supportsCustomGameplay(String lessonId) {
        return "bubble".equals(lessonId) || SortTrace.supports(lessonId) || CollectionTrace.supportsAssignmentConfig(lessonId);
    }

    AssignmentResponse save(String owner, String assignmentId, SaveAssignmentRequest request);

    void close(String owner, String assignmentId);

    void archive(String owner, String assignmentId);
}
