package edu.algoventure.controller;

import edu.algoventure.service.GameService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.GameDtos.*;

@RestController
@RequestMapping("/api/game")
public class GameController {
  private final GameService service;

  public GameController(GameService service) { this.service = service; }

  @GetMapping("/me/state") public Object state(Authentication auth) {
    return service.state(auth);
  }

  @PutMapping("/me/profile") public Object profile(Authentication auth,@Valid @RequestBody Profile v) {
    return service.profile(auth, v);
  }

  @PostMapping("/me/bubble-challenges")
  @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
  public Object issueBubbleChallenge(Authentication auth, @RequestParam(required=false) String assignmentId) {
    return service.issueBubbleChallenge(auth, assignmentId);
  }

  @PostMapping("/me/completions") public Object complete(Authentication auth,@Valid @RequestBody Completion v) {
    return service.complete(auth, v);
  }

  @GetMapping("/curriculum") public Object curriculum() {
    return service.curriculum();
  }

  @GetMapping("/leaderboard") public Object leaderboard(Authentication auth,@RequestParam(defaultValue="weekly") String period) {
    return service.leaderboard(auth, period);
  }
}
