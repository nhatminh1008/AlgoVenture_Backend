package edu.algoventure.service;

import edu.algoventure.dto.response.ClassroomResponse;

import edu.algoventure.dto.request.SaveClassroomRequest;

public interface ClassroomService {
    ClassroomResponse save(String owner, String classId, SaveClassroomRequest request);

    void archive(String owner, String classId);

    ClassroomResponse setLocked(String admin, String classId, boolean locked);
}
