package edu.algoventure.model;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hibernate.annotations.BatchSize;
import lombok.Getter;

@Entity
@Table(name = "assignment_templates")
@Getter
public class AssignmentTemplate {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Id @Column(length = 36)
    private String id;
    @Column(name = "instructor_id", nullable = false, length = 36)
    private String instructorId;
    @Column(nullable = false, length = 100)
    private String title;
    @Column(nullable = false, length = 1000)
    private String description;
    @Column(name = "locked_at")
    private OffsetDateTime lockedAt;
    @Column(name = "archived_at")
    private OffsetDateTime archivedAt;
    @OneToMany(mappedBy = "assignmentTemplate", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC")
    @BatchSize(size = 50)
    private List<AssignmentTemplateAlgorithm> algorithms = new ArrayList<>();

    protected AssignmentTemplate() {
    }

    public AssignmentTemplate(String id, String instructorId, String title, String description, String algorithmIds, String algorithmConfigs) {
        this.id = id;
        this.instructorId = instructorId;
        update(title, description, algorithmIds, algorithmConfigs);
    }

    public void update(String title, String description, String algorithmIds, String algorithmConfigs) {
        if (lockedAt != null) throw new IllegalStateException("Assignment template is locked");
        this.title = title;
        this.description = description;
        replaceAlgorithms(algorithmIds, algorithmConfigs);
    }

    public void lock(OffsetDateTime lockedAt) {
        if (this.lockedAt == null) this.lockedAt = lockedAt;
    }

    public void archive(OffsetDateTime archivedAt) {
        this.archivedAt = archivedAt;
    }

    public String getLessonIds() {
        return encode(orderedLessons().stream().map(AssignmentTemplateAlgorithm::getAlgorithmId).toList());
    }

    public String getLessonConfigs() {
        var result = new LinkedHashMap<String, JsonNode>();
        for (var lesson : orderedLessons()) if (lesson.isConfigured()) {
            try { result.put(lesson.getAlgorithmId(), JSON.readTree(lesson.getConfigJson())); }
            catch (java.io.IOException invalid) { throw new IllegalStateException("Invalid stored lesson configuration", invalid); }
        }
        return encode(result);
    }

    private List<AssignmentTemplateAlgorithm> orderedLessons() {
        return algorithms.stream().sorted(Comparator.comparingInt(AssignmentTemplateAlgorithm::getSortOrder)).toList();
    }

    private static String encode(Object value) {
        try { return JSON.writeValueAsString(value); }
        catch (java.io.IOException invalid) { throw new IllegalStateException(invalid); }
    }

    private void replaceAlgorithms(String idsJson, String configsJson) {
        try {
            List<String> ids = JSON.readValue(idsJson, new TypeReference<List<String>>() {});
            JsonNode configs = JSON.readTree(configsJson);
            if (!configs.isObject() || ids.size() != new HashSet<>(ids).size())
                throw new IllegalArgumentException("Invalid template algorithms");
            algorithms.removeIf(row -> !ids.contains(row.getAlgorithmId()));
            var current = new HashMap<String, AssignmentTemplateAlgorithm>();
            algorithms.forEach(row -> current.put(row.getAlgorithmId(), row));
            for (int index = 0; index < ids.size(); index++) {
                String algorithmId = ids.get(index);
                boolean configured = configs.has(algorithmId);
                String config = configured ? configs.get(algorithmId).toString() : "{}";
                var row = current.get(algorithmId);
                if (row == null) algorithms.add(new AssignmentTemplateAlgorithm(this, algorithmId, index + 1, config, configured));
                else row.update(index + 1, config, configured);
            }
        } catch (java.io.IOException invalid) { throw new IllegalArgumentException("Invalid assignment JSON", invalid); }
    }

}
