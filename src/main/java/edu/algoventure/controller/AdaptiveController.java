package edu.algoventure.controller;

import edu.algoventure.service.AdaptiveService;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.AdaptiveDtos.*;

@RestController
@RequestMapping("/api/game/me/practice")
public class AdaptiveController {
  private final AdaptiveService service;

  public AdaptiveController(AdaptiveService service) { this.service = service; }

  @GetMapping("/exercises")
  public Object exercises(Authentication auth,@RequestParam(required=false) UUID assignmentId) {
    return service.exercises(auth, assignmentId);
  }

  @PostMapping("/recommendations")
  
  public Object recommend(Authentication auth,@Valid @RequestBody Recommend request) {
    return service.recommend(auth, request);
  }
}
