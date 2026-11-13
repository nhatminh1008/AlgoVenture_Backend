package edu.algoventure.service;

import edu.algoventure.dto.response.ClassroomResponse;

import edu.algoventure.dto.request.SaveClassroomRequest;

import edu.algoventure.dto.request.SaveAdminClassroomRequest;

public interface ClassroomService {
  ClassroomResponse save(String owner, String classId, SaveClassroomRequest request);
  ClassroomResponse saveAsAdmin(String admin, String classId, SaveAdminClassroomRequest request);
  void assignInstructor(String admin, String classId, String instructorId);
  void archive(String actor, String classId, boolean admin);
}
