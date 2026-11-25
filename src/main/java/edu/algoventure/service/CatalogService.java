package edu.algoventure.service;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

public interface CatalogService {
    // Stored assignments can still refer to the original combined Stack and Queue lessons.
    static List<String> currentLessons(String id) {
        return switch (id) {
            case "stack" -> List.of("stack-push", "stack-pop", "stack-peek");
            case "queue" -> List.of("queue-enqueue", "queue-dequeue", "queue-peek");
            default -> List.of(id);
        };
    }

    JsonNode topics();

    JsonNode algorithmTopics();

    boolean isCurrent(String id);
}
