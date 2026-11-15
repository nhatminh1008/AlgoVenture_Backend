package edu.algoventure.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record DeliverAssignmentRequest(
    @NotNull UUID deliveryRequestId,
    @NotBlank String assignmentTemplateId,
    @NotNull LocalDate due,
    @NotEmpty List<@NotBlank String> recipientUserIds) {
}
