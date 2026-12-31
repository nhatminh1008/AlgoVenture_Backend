package edu.algoventure.service;

import edu.algoventure.dto.response.GameNotification;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class GameNotificationService {
    private final LearnerService learner;
    private final ClassroomNotices inbox;

    @Transactional(readOnly = true)
    public List<GameNotification> forLearner(Authentication auth) {
        return inbox.list(learner.user(auth));
    }
}
