package edu.algoventure.controller;

import edu.algoventure.service.InstructorService;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import static edu.algoventure.dto.PortalDtos.*;

@RestController
@RequestMapping("/api/instructor")
public class InstructorController {
  private final InstructorService service;

  public InstructorController(InstructorService service) { this.service = service; }

  @GetMapping("/state")
  public Map<String, Object> state(Authentication a) {
    return service.state(a);
  }

  @GetMapping("/curriculum")
  public Object curriculum() {
    return service.curriculum();
  }

  @GetMapping("/classes/{id}/practice")
  public Object practice(Authentication a,@PathVariable String id) {
    return service.practice(a, id);
  }

  @PostMapping("/classes")
  @ResponseStatus(HttpStatus.CREATED)
  public Object createClass(Authentication a, @Valid @RequestBody Classroom v) {
    return service.createClass(a, v);
  }

  @PutMapping("/classes/{id}")
  public Object updateClass(Authentication a, @PathVariable String id, @Valid @RequestBody Classroom v) {
    return service.updateClass(a, id, v);
  }

  @PostMapping("/assignments")
  @ResponseStatus(HttpStatus.CREATED)
  public Object createAssignment(Authentication a, @Valid @RequestBody Assignment v) {
    return service.createAssignment(a, v);
  }

  @PutMapping("/assignments/{id}")
  public Object updateAssignment(
      Authentication a, @PathVariable String id, @Valid @RequestBody Assignment v) {
    return service.updateAssignment(a, id, v);
  }

  @PostMapping("/quizzes")
  @ResponseStatus(HttpStatus.CREATED)
  public Object createQuiz(Authentication a, @Valid @RequestBody Quiz v) {
    return service.createQuiz(a, v);
  }

  @PutMapping("/quizzes/{id}")
  public Object updateQuiz(Authentication a, @PathVariable String id, @Valid @RequestBody Quiz v) {
    return service.updateQuiz(a, id, v);
  }

  @DeleteMapping("/quizzes/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteQuiz(Authentication a, @PathVariable String id) {
    service.deleteQuiz(a, id);
  }

  @GetMapping("/classes/{cid}/materials")
  public Object materials(Authentication a, @PathVariable String cid) {
    return service.materials(a, cid);
  }

  @PostMapping("/classes/{cid}/materials")
  @ResponseStatus(HttpStatus.CREATED)
  public Object upload(
      Authentication a,
      @PathVariable String cid,
      @RequestParam MultipartFile file,
      @RequestParam String title,
      @RequestParam(defaultValue = "") String description)
      throws IOException {
    return service.upload(a, cid, file, title, description);
  }

  @GetMapping("/classes/{cid}/materials/{id}/download")
  public ResponseEntity<byte[]> download(
      Authentication a, @PathVariable String cid, @PathVariable String id) {
    return service.download(a, cid, id);
  }

  @DeleteMapping("/classes/{cid}/materials/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteMaterial(Authentication a, @PathVariable String cid, @PathVariable String id) {
    service.deleteMaterial(a, cid, id);
  }
}
