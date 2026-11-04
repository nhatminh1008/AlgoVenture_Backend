package edu.algoventure.controller;

import edu.algoventure.service.LearnerService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.LearnerDtos.*;

@RestController
@RequestMapping("/api/learner")
public class LearnerController {
  private final LearnerService service;

  public LearnerController(LearnerService service) { this.service = service; }

  @GetMapping("/classes") public Object classes(Authentication a) {
    return service.classes(a);
  }

  @PostMapping("/classes/join") @ResponseStatus(org.springframework.http.HttpStatus.CREATED) public Object join(Authentication a,@Valid @RequestBody Join v) {
    return service.join(a, v);
  }

  @DeleteMapping("/classes/{cid}") @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT) public void leave(Authentication a,@PathVariable String cid) {
    service.leave(a, cid);
  }

  @GetMapping("/classes/{cid}/assignments") public Object assignments(Authentication a,@PathVariable String cid) {
    return service.assignments(a, cid);
  }

  @GetMapping("/assignments/{id}") public Object assignment(Authentication a,@PathVariable String id) {
    return service.assignment(a, id);
  }

  @PostMapping("/assignments/{id}/attempts")
  @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
  @SuppressWarnings("unchecked")
  public Object submit(Authentication a,@PathVariable String id,@Valid @RequestBody Submit v) {
    return service.submit(a, id, v);
  }

  @GetMapping("/assignments/{id}/attempts") public Object attempts(Authentication a,@PathVariable String id) {
    return service.attempts(a, id);
  }
}
