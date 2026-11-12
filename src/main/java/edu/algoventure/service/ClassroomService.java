package edu.algoventure.service;

import edu.algoventure.dto.response.ClassroomResponse;

import edu.algoventure.dto.request.SaveClassroomRequest;

import java.util.Map;

public interface ClassroomService {
  ClassroomResponse save(String owner, String classId, SaveClassroomRequest request);
}
