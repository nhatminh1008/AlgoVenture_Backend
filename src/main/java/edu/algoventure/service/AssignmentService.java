package edu.algoventure.service;

import edu.algoventure.dto.response.AssignmentResponse;

import edu.algoventure.dto.request.SaveAssignmentRequest;

import java.util.Map;

public interface AssignmentService {
  AssignmentResponse save(String owner, String assignmentId, SaveAssignmentRequest request);
}
