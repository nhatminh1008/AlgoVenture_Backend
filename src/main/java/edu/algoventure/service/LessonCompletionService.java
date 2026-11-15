package edu.algoventure.service;

import edu.algoventure.dto.request.CompleteLessonRequest;

public interface LessonCompletionService {
    void complete(String userId, CompleteLessonRequest request);
}
