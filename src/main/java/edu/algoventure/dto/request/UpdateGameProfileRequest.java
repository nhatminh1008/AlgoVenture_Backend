package edu.algoventure.dto.request;

import edu.algoventure.enums.Avatar;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateGameProfileRequest {
    @NotBlank
    @Size(max = 24)
    private String name;
    @NotNull
    private Avatar avatar;
    @Size(max = 500000)
    @Pattern(regexp = "data:image/(jpeg|png|webp);base64,[A-Za-z0-9+/=]+")
    private String avatarImage;
}
