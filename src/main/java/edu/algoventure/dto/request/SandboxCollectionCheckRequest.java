package edu.algoventure.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public record SandboxCollectionCheckRequest(
        @NotNull @Pattern(regexp = "stack|queue") String type,
        @NotNull @Size(min = 1, max = 16) List<@NotBlank @Size(max = 32) String> commands,
        @NotNull @Pattern(regexp = "output|complexity") String question,
        @NotBlank @Size(max = 1200) String answer) {
}
