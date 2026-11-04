package edu.algoventure.dto;

import jakarta.validation.constraints.NotNull;
import java.util.*;
import org.springframework.web.bind.annotation.*;

public final class AdaptiveDtos {
  private AdaptiveDtos() {}

  public record Recommend(@NotNull UUID clientRequestId,UUID assignmentId) {}
}
