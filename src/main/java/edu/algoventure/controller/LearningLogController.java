package edu.algoventure.controller;

import edu.algoventure.dto.GameplayLogDtos;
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

  @PutMapping(value="/{id}", params="!format")
  public Object upload(Authentication auth,@PathVariable UUID id,@Valid @RequestBody Upload v) {
    return service.upload(auth, id, v);
  }

  @PutMapping(value="/{id}", params="format=gameplay-v1")
  public Object uploadGameplay(Authentication auth, @PathVariable UUID id,
      @Valid @RequestBody GameplayLogDtos.Upload upload) {
    return service.uploadGameplay(auth, id, upload);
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
