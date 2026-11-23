package edu.algoventure.dto.response;

public record GameNotification(String classroomId, String assignmentId, String assignmentTitle,
                               String lessonId, String kind, Integer level, String attemptId) {}
