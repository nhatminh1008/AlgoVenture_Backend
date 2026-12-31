package edu.algoventure.dto.response;

public record GameNotification(String classroomId, String assignmentId, String assignmentTitle,
                               String lessonId, String kind, Integer level, String attemptId, String title,
                               String id, boolean read, String message, String createdAt) {
    public GameNotification(String classroomId, String assignmentId, String assignmentTitle, String lessonId,
                            String kind, Integer level, String attemptId, String title) {
        this(classroomId,assignmentId,assignmentTitle,lessonId,kind,level,attemptId,title,null,false,null,null);
    }
    public GameNotification(String classroomId, String assignmentId, String assignmentTitle,
                            String lessonId, String kind, Integer level, String attemptId) {
        this(classroomId, assignmentId, assignmentTitle, lessonId, kind, level, attemptId, null);
    }
}
