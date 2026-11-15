package edu.algoventure.dto.request;

import jakarta.validation.constraints.NotNull;

public record SetClassroomLockRequest(@NotNull Boolean locked) {
}
