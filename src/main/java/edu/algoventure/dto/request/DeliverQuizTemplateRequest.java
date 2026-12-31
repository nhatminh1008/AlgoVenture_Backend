package edu.algoventure.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public record DeliverQuizTemplateRequest(
        @NotNull UUID deliveryRequestId,
        @NotBlank @Size(max = 36) String quizTemplateId,
        LocalDate due,
        LocalTime dueTime,
        @NotEmpty List<@NotBlank @Size(max = 36) String> recipientUserIds,
        @Positive Integer durationMinutes) {
    public DeliverQuizTemplateRequest(UUID requestId, String templateId, LocalDate due, LocalTime dueTime,
                                      List<String> recipientUserIds) {
        this(requestId, templateId, due, dueTime, recipientUserIds, null);
    }
}
