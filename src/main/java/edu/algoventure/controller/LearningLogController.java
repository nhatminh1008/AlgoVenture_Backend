package edu.algoventure.controller;

import edu.algoventure.service.LearningLogService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.LearningLogDtos.*;

@RestController
@RequestMapping("/api/game/me/learning-attempts")
public class LearningLogController {
  private final LearningLogService service;

  public LearningLogController(LearningLogService service) { this.service = service; }

  @PutMapping("/{id}")
  public Object upload(Authentication auth,@PathVariable UUID id,@Valid @RequestBody Upload v) {
    return service.upload(auth, id, v);
  }

  @GetMapping("/{id}") public Object get(Authentication auth,@PathVariable UUID id) {
    return service.get(auth, id);
  }

  @GetMapping("/{id}/observations")
  @SuppressWarnings("unchecked")
  public Object observations(Authentication auth,@PathVariable UUID id) {
    return service.observations(auth, id);
  }
}
