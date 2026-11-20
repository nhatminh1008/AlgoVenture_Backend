package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.model.Algorithm;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.service.CatalogService;
import edu.algoventure.cache.VersionedCache;

import java.io.IOException;
import java.util.*;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class CatalogServiceImpl implements CatalogService {
    private final ObjectMapper json;
    private final AlgorithmRepository algorithms;
    private final JsonNode topics;
    private final VersionedCache cache;

    // Old combined assignments require all three current operations. Keep their stored IDs/history.
    public static List<String> currentLessons(String id) {
        return switch (id) {
            case "stack" -> List.of("stack-push", "stack-pop", "stack-peek");
            case "queue" -> List.of("queue-enqueue", "queue-dequeue", "queue-peek");
            default -> List.of(id);
        };
    }

    public CatalogServiceImpl(ObjectMapper json, AlgorithmRepository algorithms, VersionedCache cache) throws IOException {
        this.json = json;
        this.algorithms = algorithms;
        this.cache = cache;
        try (var input = new ClassPathResource("curriculum.json").getInputStream()) {
            this.topics = json.readTree(input);
        }
    }

    /**
     * Curriculum is file-backed product content, not a database entity.
     */
    public JsonNode topics() {
        return topics;
    }

    @Override
    public JsonNode algorithmTopics() {
        return cache.value("algorithms","topics",JsonNode.class,this::loadAlgorithmTopics);
    }

    private JsonNode loadAlgorithmTopics() {
        Map<String, Algorithm> lessonsById = new HashMap<>();
        algorithms.findCurrent(AlgorithmStatus.RETIRED).forEach(lesson -> lessonsById.put(lesson.getId(), lesson));

        Map<String, ObjectNode> groups = new LinkedHashMap<>();
        for (JsonNode topic : topics) {
            ObjectNode group = topic.deepCopy();
            group.putArray("lessons");
            groups.put(group.path("id").asText(), group);
        }
        for (JsonNode topic : topics) {
            for (JsonNode entry : topic.path("lessons")) {
                Algorithm lesson = lessonsById.get(entry.get(0).asText());
                if (lesson == null) continue;
                ObjectNode group = groups.get(lesson.getTopicId());
                if (group != null) group.withArray("lessons").addArray().add(lesson.getId()).add(lesson.getName());
            }
        }
        return json.createArrayNode().addAll(groups.values());
    }

    public boolean isCurrent(String id) {
        for (JsonNode topic : topics)
            for (JsonNode lesson : topic.path("lessons"))
                if (lesson.get(0).asText().equals(id)) return true;
        return false;
    }

}
