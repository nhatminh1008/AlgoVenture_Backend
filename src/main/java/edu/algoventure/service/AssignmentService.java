package edu.algoventure.service;

import edu.algoventure.dto.response.AssignmentResponse;

import edu.algoventure.dto.request.SaveAssignmentRequest;

public interface AssignmentService {
  AssignmentResponse save(String owner, String assignmentId, SaveAssignmentRequest request);
  void close(String owner, String assignmentId);
  void archive(String owner, String assignmentId);
}
