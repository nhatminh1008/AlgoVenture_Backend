package edu.algoventure.service;

import edu.algoventure.dto.response.LearningAttemptResponse;
import edu.algoventure.dto.response.LearningObservationsResponse;

import edu.algoventure.dto.response.LearningUploadResponse;

import edu.algoventure.dto.request.UploadBubbleAttemptRequest;
import edu.algoventure.dto.request.UploadGameplayAttemptRequest;

import java.util.Map;
import java.util.UUID;

import org.springframework.security.core.Authentication;

public interface LearningLogService {
    String owner(Authentication auth);

    LearningUploadResponse upload(Authentication auth, UUID id, UploadBubbleAttemptRequest uploadRequest);

    LearningUploadResponse uploadGameplay(Authentication auth, UUID id, UploadGameplayAttemptRequest uploadRequest);

    LearningAttemptResponse read(String uid, UUID id);

    LearningAttemptResponse get(Authentication auth, UUID id);

    LearningObservationsResponse observations(Authentication auth, UUID id);

}
