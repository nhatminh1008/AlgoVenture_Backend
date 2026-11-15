package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.service.CatalogService;
import java.io.IOException;
import java.util.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class CatalogServiceImpl implements CatalogService {
  private record TopicName(String name, String label) {}

  private static final Map<String, TopicName> TOPIC_NAMES = Map.of(
      "array", new TopicName("Array", "Mảng"),
      "linked", new TopicName("Linked List", "Danh sách liên kết"),
      "stack", new TopicName("Stack", "Ngăn xếp"),
      "queue", new TopicName("Queue", "Hàng đợi"),
      "tree", new TopicName("Tree", "Cây"),
      "graph", new TopicName("Graph", "Đồ thị"));

  private final ObjectMapper json;
  private final AlgorithmRepository algorithms;
  private final JsonNode topics;

  // Old combined assignments require all three current operations. Keep their stored IDs/history.
  public static List<String> currentLessons(String id) {
    return switch (id) {
      case "stack" -> List.of("stack-push", "stack-pop", "stack-peek");
      case "queue" -> List.of("queue-enqueue", "queue-dequeue", "queue-peek");
      default -> List.of(id);
    };
  }

  public CatalogServiceImpl(ObjectMapper json, AlgorithmRepository algorithms) throws IOException {
    this.json = json;
    this.algorithms = algorithms;
    try (var input = new ClassPathResource("curriculum.json").getInputStream()) {
      this.topics = json.readTree(input);
    }
  }

  /** Curriculum is file-backed product content, not a database entity. */
  public JsonNode topics() { return topics; }

  @Override
  public JsonNode classroomTopics(boolean includeLegacyTopics) {
    Map<String, String> topicByLesson = new HashMap<>();
    algorithms.findCurrent(AlgorithmStatus.RETIRED)
        .forEach(lesson -> topicByLesson.put(lesson.getId(), lesson.getTopicId()));
    Map<String, JsonNode> definitions = new LinkedHashMap<>();
    Map<String, ObjectNode> groups = new LinkedHashMap<>();
    for (JsonNode topic : topics) {
      String id = topic.path("id").asText();
      definitions.put(id, topic);
      // Existing classrooms retain the lesson scope of the topic they were created with.
      if (includeLegacyTopics) groups.put(id, topic.deepCopy());
    }
    for (var entry : definitions.entrySet()) {
      for (JsonNode lesson : entry.getValue().path("lessons")) {
        String id = topicByLesson.get(lesson.get(0).asText());
        if (id == null || (includeLegacyTopics && id.equals(entry.getKey()))) continue;
        groups.computeIfAbsent(id, key -> emptyTopic(key, definitions.get(key)))
            .withArray("lessons").add(lesson);
      }
    }
    return json.createArrayNode().addAll(groups.values());
  }

  private ObjectNode emptyTopic(String id, JsonNode definition) {
    ObjectNode topic;
    if (definition != null) {
      topic = definition.deepCopy();
    } else {
      var name = TOPIC_NAMES.getOrDefault(id, new TopicName(id, id));
      topic = json.createObjectNode().put("id", id).put("name", name.name()).put("label", name.label());
    }
    topic.putArray("lessons");
    return topic;
  }

  public boolean isCurrent(String id) {
    for (JsonNode topic : topics)
      for (JsonNode lesson : topic.path("lessons"))
        if (lesson.get(0).asText().equals(id)) return true;
    return false;
  }

  public Set<String> lessons(String topicId) {
    for (JsonNode topic : classroomTopics(true))
      if (topic.path("id").asText().equals(topicId)) {
        Set<String> ids = new HashSet<>();
        topic.path("lessons").forEach(l -> ids.add(l.get(0).asText()));
        return ids;
      }
    throw ApplicationException.validationFailed("Chủ đề không hợp lệ.");
  }
}
