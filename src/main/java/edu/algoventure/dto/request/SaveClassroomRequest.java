package edu.algoventure.dto.request;

import edu.algoventure.enums.ClassroomLevel;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class SaveClassroomRequest {
    @NotBlank
    @Size(max = 100)
    private String name;
    @NotNull
    @Size(max = 500)
    private String description;
    @NotBlank
    private String topicId;
    @NotNull
    private ClassroomLevel level;
}
