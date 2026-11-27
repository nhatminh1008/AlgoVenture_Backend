package edu.algoventure.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.time.LocalTime;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import java.util.List;
import java.util.UUID;

public record DeliverAssignmentRequest(
    @NotNull UUID deliveryRequestId,
    @NotBlank String assignmentTemplateId,
    @NotNull LocalDate due,
    @NotEmpty List<@NotBlank String> recipientUserIds,
    LocalTime dueTime,
    @Min(1) @Max(100) Integer maxAttempts,
    Boolean allowRetake) {

    public DeliverAssignmentRequest(UUID deliveryRequestId, String assignmentTemplateId, LocalDate due,
                                    List<String> recipientUserIds) {
        this(deliveryRequestId, assignmentTemplateId, due, recipientUserIds, null, null, null);
    }
}
