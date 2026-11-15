package edu.algoventure.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Set;

public interface CatalogService {
  static List<String> currentLessons(String id) {
    return switch (id) {
      case "stack" -> List.of("stack-push", "stack-pop", "stack-peek");
      case "queue" -> List.of("queue-enqueue", "queue-dequeue", "queue-peek");
      default -> List.of(id);
    };
  }

  JsonNode topics();
  JsonNode classroomTopics(boolean includeLegacyTopics);
  boolean isCurrent(String id);
  Set<String> lessons(String topicId);
}
