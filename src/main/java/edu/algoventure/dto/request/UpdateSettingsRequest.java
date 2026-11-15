package edu.algoventure.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.util.Map;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class UpdateSettingsRequest {
    @NotBlank
    @Size(max = 100)
    private String platformName;
    private boolean maintenance;
    private Map<String, @NotBlank @Size(max = 100) String> topicNames;
}
