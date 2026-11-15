package edu.algoventure.model;

import edu.algoventure.enums.AssignmentStatus;

import jakarta.persistence.*;

import java.time.LocalDate;
import java.util.*;
import java.io.IOException;
import java.time.OffsetDateTime;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hibernate.annotations.BatchSize;
import lombok.Getter;

@Entity
@Table(name = "assignments")
@Getter
public class Assignment {
    private static final ObjectMapper JSON = new ObjectMapper();
    @Id
    @Column(nullable = false, length = 36)
    private String id;
    @Column(name = "class_id", nullable = false, length = 36)
    private String classId;
    @Column(nullable = false, length = 100)
    private String title;
    @Column(nullable = false, length = 1000)
    private String description;
    @Column(nullable = false, length = 20)
    private AssignmentStatus status;
    @Column
    private LocalDate due;
    @OneToMany(mappedBy = "assignment", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC")
    @BatchSize(size = 50)
    private List<AssignmentLesson> assignedLessons = new ArrayList<>();

    // Preserve the service/API contract while the normalized rows are the sole storage source.
    public String getLessonIds() {
        return encode(orderedLessons().stream().map(AssignmentLesson::getLessonId).toList());
    }

    public String getLessonConfigs() {
        var result = new LinkedHashMap<String, JsonNode>();
        for (var lesson : orderedLessons())
            if (lesson.isConfigured()) {
                try {
                    result.put(lesson.getLessonId(), JSON.readTree(lesson.getConfigJson()));
                } catch (IOException invalid) {
                    throw new IllegalStateException("Invalid stored lesson configuration", invalid);
                }
            }
        return encode(result);
    }

    private List<AssignmentLesson> orderedLessons() {
        return assignedLessons.stream().sorted(Comparator.comparingInt(AssignmentLesson::getSortOrder)).toList();
    }

    private static String encode(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (IOException invalid) {
            throw new IllegalStateException(invalid);
        }
    }

    private void replaceLessons(String idsJson, String configsJson) {
        try {
            List<String> ids = JSON.readValue(idsJson, new TypeReference<List<String>>() {
            });
            JsonNode configs = JSON.readTree(configsJson);
            if (!configs.isObject() || ids.size() != new HashSet<>(ids).size())
                throw new IllegalArgumentException("Invalid assignment lessons");
            assignedLessons.removeIf(row -> !ids.contains(row.getLessonId()));
            var current = new HashMap<String, AssignmentLesson>();
            assignedLessons.forEach(row -> current.put(row.getLessonId(), row));
            for (int index = 0; index < ids.size(); index++) {
                String lesson = ids.get(index);
                boolean configured = configs.has(lesson);
                String config = configured ? configs.get(lesson).toString() : "{}";
                var row = current.get(lesson);
                if (row == null) assignedLessons.add(new AssignmentLesson(this, lesson, index + 1, config, configured));
                else row.update(index + 1, config, configured);
            }
        } catch (IOException invalid) {
            throw new IllegalArgumentException("Invalid assignment JSON", invalid);
        }
    }

    @Column(name = "archived_at")
    private OffsetDateTime archivedAt;

    public void archive(OffsetDateTime at) {
        archivedAt = at;
    }

    protected Assignment() {
    }

    public Assignment(String id, String classId, String title, String description, AssignmentStatus status, LocalDate due, String lessonIds, String lessonConfigs) {
        this.id = id;
        this.classId = classId;
        this.title = title;
        this.description = description;
        this.status = status;
        this.due = due;
        replaceLessons(lessonIds, lessonConfigs);
    }

    public void close() {
        status = AssignmentStatus.CLOSED;
    }

    public void update(String title, String description, AssignmentStatus status, LocalDate due, String lessonIds, String lessonConfigs) {
        this.title = title;
        this.description = description;
        this.status = status;
        this.due = due;
        replaceLessons(lessonIds, lessonConfigs);
    }
}
