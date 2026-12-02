package edu.algoventure.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record SaveQuizTemplateRequest(
        @NotBlank(message = "Tên bộ câu hỏi cần có từ 1 đến 100 ký tự.")
        @Size(max = 100, message = "Tên bộ câu hỏi cần có từ 1 đến 100 ký tự.") String title,
        @NotNull(message = "Hướng dẫn tối đa 1000 ký tự.")
        @Size(max = 1000, message = "Hướng dẫn tối đa 1000 ký tự.") String description,
        @NotNull(message = "Thêm ít nhất một câu hỏi.")
        @Size(max = 50, message = "Mỗi bộ có tối đa 50 câu hỏi.") List<@NotNull @Valid QuizQuestionRequest> questions) {}
