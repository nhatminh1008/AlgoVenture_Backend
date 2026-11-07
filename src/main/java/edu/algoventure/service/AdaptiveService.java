package edu.algoventure.service;

import edu.algoventure.model.PracticeCatalog;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import static edu.algoventure.dto.AdaptiveDtos.*;

public interface AdaptiveService {
    String owner(Authentication auth);
    List<PracticeCatalog.Exercise> eligible(String uid, UUID assignmentId);
    Object exercises(Authentication auth, UUID assignmentId);
    Object recommend(Authentication auth, Recommend request);
}
