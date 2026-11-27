package edu.algoventure.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

public record AddQuizRecipientsRequest(@NotEmpty List<@NotBlank @Size(max = 36) String> recipientUserIds) {}
