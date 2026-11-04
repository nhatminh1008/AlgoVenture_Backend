package edu.algoventure.controller;

import edu.algoventure.service.AdminService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.AdminDtos.*;
import static edu.algoventure.dto.PortalDtos.*;

@RestController
@RequestMapping("/api/admin")
public class AdminController {
  private final AdminService service;

  public AdminController(AdminService service) { this.service = service; }

  @GetMapping("/users")
  public Object allUsers() {
    return service.allUsers();
  }

  @PostMapping("/users")
  @ResponseStatus(HttpStatus.CREATED)
  public Object createUser(Authentication a, @Valid @RequestBody CreateUser v) {
    return service.createUser(a, v);
  }

  @PutMapping("/users/{id}")
  public Object updateUser(Authentication a, @PathVariable String id, @Valid @RequestBody UpdateUser v) {
    return service.updateUser(a, id, v);
  }

  @GetMapping("/algorithms")
  public Object algorithms() {
    return service.algorithms();
  }

  @PutMapping("/algorithms/{id}")
  public Object configure(Authentication a, @PathVariable String id, @Valid @RequestBody Algorithm v) {
    return service.configure(a, id, v);
  }

  @GetMapping("/features")
  public Object features() {
    return service.features();
  }

  @PutMapping("/features/{id}")
  public Object toggle(Authentication a, @PathVariable String id, @Valid @RequestBody Feature v) {
    return service.toggle(a, id, v);
  }

  @GetMapping("/settings")
  public Object settings() {
    return service.settings();
  }

  @PutMapping("/settings")
  public Object settings(Authentication a, @Valid @RequestBody Settings v) {
    return service.settings(a, v);
  }

  @GetMapping("/analytics")
  public Object analytics() {
    return service.analytics();
  }

  @GetMapping("/export")
  public Object export() {
    return service.export();
  }

  @GetMapping("/classes")
  public Object classes() {
    return service.classes();
  }

  @PutMapping("/classes/{id}/instructor")
  public Object assignInstructor(
      Authentication a, @PathVariable String id, @Valid @RequestBody AssignInstructor v) {
    return service.assignInstructor(a, id, v);
  }

  @PostMapping("/classes/{id}/members")
  @ResponseStatus(HttpStatus.CREATED)
  public Object enroll(Authentication a, @PathVariable String id, @Valid @RequestBody Enrollment v) {
    return service.enroll(a, id, v);
  }

  @GetMapping("/classes/{id}/members")
  public Object members(@PathVariable String id) {
    return service.members(id);
  }

  @DeleteMapping("/classes/{id}/members/{uid}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void unenroll(Authentication a, @PathVariable String id, @PathVariable String uid) {
    service.unenroll(a, id, uid);
  }
}
