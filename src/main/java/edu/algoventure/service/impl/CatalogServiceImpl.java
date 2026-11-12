package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.*;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.service.CatalogService;
import java.io.IOException;
import java.util.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class CatalogServiceImpl implements CatalogService {
  private final JsonNode topics;

  // Old combined assignments require all three current operations. Keep their stored IDs/history.
  public static List<String> currentLessons(String id) {
    return switch (id) {
      case "stack" -> List.of("stack-push", "stack-pop", "stack-peek");
      case "queue" -> List.of("queue-enqueue", "queue-dequeue", "queue-peek");
      default -> List.of(id);
    };
  }

  public CatalogServiceImpl(ObjectMapper json) throws IOException {
    try (var input = new ClassPathResource("curriculum.json").getInputStream()) {
      this.topics = json.readTree(input);
    }
  }

  /** Curriculum is file-backed product content, not a database entity. */
  public JsonNode topics() { return topics; }

  public boolean isCurrent(String id) {
    for (JsonNode topic : topics)
      for (JsonNode lesson : topic.path("lessons"))
        if (lesson.get(0).asText().equals(id)) return true;
    return false;
  }

  public Set<String> lessons(String topicId) {
    for (JsonNode topic : topics)
      if (topic.path("id").asText().equals(topicId)) {
        Set<String> ids = new HashSet<>();
        topic.path("lessons").forEach(l -> ids.add(l.get(0).asText()));
        return ids;
      }
    throw ApplicationException.validationFailed("Chủ đề không hợp lệ.");
  }
}
