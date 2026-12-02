package edu.algoventure.dto.request;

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
public class QuizOptionRequest {
    private static final String INVALID_CHOICE = "lựa chọn không hợp lệ hoặc vượt quá 500 ký tự.";

    @NotBlank(message = INVALID_CHOICE)
    @Size(max = 100, message = INVALID_CHOICE)
    private String id;
    @NotNull(message = "hãy nhập nội dung cho lựa chọn này.")
    @Size(max = 500, message = INVALID_CHOICE)
    private String text;
}
