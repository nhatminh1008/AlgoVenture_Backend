package edu.algoventure.dto.request;

import edu.algoventure.enums.AssignmentStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalTime;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class SaveAssignmentRequest {
    @NotBlank
    private String classId;
    @NotBlank
    @Size(max = 100)
    private String title;
    @NotNull
    @Size(max = 1000)
    private String description;
    @NotNull
    private AssignmentStatus status;
    private LocalDate due;
    private LocalTime dueTime;
    @Min(1) @Max(100)
    private Integer maxAttempts;
    private Boolean allowRetake;
    @NotEmpty
    @Size(max = 25)
    private List<@NotBlank String> lessonIds;
    @Size(max = 25)
    private Map<String, @NotNull @Valid AssignmentLessonConfigRequest> lessonConfigs;

    public SaveAssignmentRequest(String classId, String title, String description, AssignmentStatus status,
                                 LocalDate due, List<String> lessonIds, Map<String, AssignmentLessonConfigRequest> lessonConfigs) {
        this(classId, title, description, status, due, null, null, null, lessonIds, lessonConfigs);
    }

    public SaveAssignmentRequest(String classId, String title, String description, AssignmentStatus status, LocalDate due, List<String> lessonIds) {
        this(classId, title, description, status, due, lessonIds, Map.of());
    }
}
