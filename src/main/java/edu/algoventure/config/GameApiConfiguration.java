package edu.algoventure.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.dto.request.GameplayEventRequest;
import edu.algoventure.dto.request.UploadGameplayAttemptRequest;
import edu.algoventure.dto.response.GameNotification;
import edu.algoventure.dto.response.GameProfileResponse;
import edu.algoventure.dto.response.GameStateResponse;
import edu.algoventure.dto.response.LearningUploadResponse;
import edu.algoventure.dto.response.LessonAttemptScore;
import edu.algoventure.dto.response.LessonRuleResponse;
import edu.algoventure.dto.response.PlayerAchievement;
import edu.algoventure.dto.response.SearchChallengeResponse;
import edu.algoventure.service.GameSyncService;
import edu.algoventure.service.SearchChallengeService.SearchDeck;
import jakarta.validation.Validator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;

@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class GameApiConfiguration {
    private final ObjectMapper json;
    private final Validator validator;

    @EventListener(ApplicationReadyEvent.class)
    public void prepareSerializers() {
        // Jackson builds serializers under a shared lock. Avoid serializing the first wave of
        // classroom joins behind that lock. No users, game state or challenges are created here.
        for (Class<?> type : List.of(GameStateResponse.class, GameProfileResponse.class, LessonRuleResponse.class,
                PlayerAchievement.class, GameNotification.class, SearchDeck.class, SearchChallengeResponse.class,
                GameSyncService.Status.class, LearningUploadResponse.class, LessonAttemptScore.class))
            json.writerFor(type);
        // A class can finish its first game together. Resolve nested payload metadata once,
        // without creating synthetic submissions or holding a database connection.
        for (Class<?> type : List.of(CompleteLessonRequest.class, GameplayActionRequest.class,
                UploadGameplayAttemptRequest.class, GameplayEventRequest.class)) {
            json.readerFor(type);
            validator.getConstraintsForClass(type);
        }
    }
}
