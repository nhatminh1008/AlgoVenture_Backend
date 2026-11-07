package edu.algoventure.service;

import edu.algoventure.dto.GameplayLogDtos;
import edu.algoventure.exception.ApiException;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import static edu.algoventure.dto.LearningLogDtos.*;

public interface LearningLogService {
    String owner(Authentication auth);
    Object upload(Authentication auth, UUID id, Upload uploadRequest);
    Object uploadGameplay(Authentication auth, UUID id, GameplayLogDtos.Upload uploadRequest);
    Map<String, Object> read(String uid, UUID id);
    Object get(Authentication auth, UUID id);
    Object observations(Authentication auth, UUID id);

    static ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, message);
    }
}
