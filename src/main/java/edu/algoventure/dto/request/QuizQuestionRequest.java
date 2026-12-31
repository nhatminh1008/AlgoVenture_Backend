package edu.algoventure.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class QuizQuestionRequest {
    private static final String INVALID_POINTS = "điểm phải là số nguyên từ 1 đến 20.";

    @NotBlank(message = "mã câu hỏi không hợp lệ.")
    @Size(max = 100, message = "mã câu hỏi không hợp lệ.")
    private String id;
    @NotNull(message = "nhập nội dung câu hỏi.")
    @Size(max = 2000, message = "nội dung câu hỏi tối đa 2000 ký tự.")
    private String prompt;
    @NotNull(message = "cần từ 2 đến 6 lựa chọn.")
    @Size(max = 6, message = "cần từ 2 đến 6 lựa chọn.")
    private List<@NotNull @Valid QuizOptionRequest> options;
    @Size(max = 100, message = "đáp án đúng không còn trong các lựa chọn.")
    private String correctOptionId;
    @Size(max = 6)
    private List<@NotBlank @Size(max = 100) String> correctOptionIds;
    @Size(max = 2000, message = "giải thích tối đa 2000 ký tự.")
    private String explanation;
    @NotNull(message = INVALID_POINTS)
    @Min(value = 1, message = INVALID_POINTS)
    @Max(value = 20, message = INVALID_POINTS)
    @Digits(integer = 2, fraction = 0, message = INVALID_POINTS)
    private BigDecimal points;

    public List<String> getCorrectOptionIds() {
        if (correctOptionIds != null) return correctOptionIds;
        return correctOptionId == null || correctOptionId.isBlank() ? List.of() : List.of(correctOptionId);
    }
}
