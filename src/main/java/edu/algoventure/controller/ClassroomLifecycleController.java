package edu.algoventure.controller;

import edu.algoventure.dto.response.GameNotification;
import edu.algoventure.service.*;
import edu.algoventure.service.ClassroomOperations.Change;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ClassroomLifecycleController {
    private final ClassroomOperations operations;
    private final InstructorService instructor;
    private final LearnerService learner;
    private final ClassroomNotices notices;
    private final AccountService accounts;
    private final ClassroomResults results;
    public record Note(String reason){}
    public record Schedule(Instant startsAt,Instant endsAt,String message,java.util.UUID eventId){}

    @GetMapping("/learner/class-history")
    public ResponseEntity<List<ClassroomResults.PastClass>> history(Authentication auth) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(results.history(learner.user(auth)));
    }

    @PostMapping("/instructor/classes/{cid}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restore(Authentication auth,@PathVariable String cid) {
        operations.restore(instructor.owner(auth),cid);
    }
    @GetMapping("/instructor/classes/{cid}/roster")
    public ResponseEntity<ClassroomOperations.Roster> roster(Authentication auth,@PathVariable String cid) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(operations.roster(instructor.owner(auth),cid));
    }

    @GetMapping("/instructor/classes/{cid}/departures")
    public List<ClassroomOperations.Departure> departures(Authentication auth,@PathVariable String cid) {
        return operations.departures(instructor.owner(auth),cid);
    }
    @PostMapping("/instructor/classes/{cid}/members/{uid}/{action:remove|allow-return}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void member(Authentication auth,@PathVariable String cid,@PathVariable String uid,
                       @PathVariable String action,@RequestBody(required=false) Note note) {
        operations.member(instructor.owner(auth),cid,uid,action.equals("remove"),note==null?null:note.reason());
    }
    @PostMapping("/instructor/assignments/{id}/{action:close|cancel}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void finish(Authentication auth,@PathVariable String id,@PathVariable String action,@RequestBody Note note) {
        operations.finish(instructor.owner(auth),id,note.reason(),action.equals("cancel"));
    }
    @PostMapping("/instructor/assignments/{id}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restoreWork(Authentication auth,@PathVariable String id) {
        operations.restoreWork(instructor.owner(auth),id);
    }
    @PostMapping("/instructor/assignments/{id}/{action:extend|recipients|replacement|makeup|incident}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void change(Authentication auth,@PathVariable String id,@PathVariable String action,@RequestBody Change change) {
        operations.change(instructor.owner(auth),id,action,change);
    }
    @GetMapping("/instructor/classes/{cid}/gradebook")
    public ResponseEntity<ClassroomResults.Gradebook> gradebook(Authentication auth,@PathVariable String cid) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(operations.gradebook(instructor.owner(auth),cid));
    }
    @PostMapping("/instructor/classes/{cid}/export")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void export(Authentication auth,@PathVariable String cid) {
        operations.export(instructor.owner(auth),cid);
    }
    @GetMapping(value="/instructor/classes/{cid}/export",produces="text/csv")
    public ResponseEntity<byte[]> download(Authentication auth,@PathVariable String cid) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=gradebook.csv")
                .body(operations.download(instructor.owner(auth),cid));
    }
    @GetMapping("/instructor/notices")
    public List<GameNotification> notifications(Authentication auth) {
        return notices.list(instructor.owner(auth));
    }
    @PostMapping("/instructor/notices/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void readInstructor(Authentication auth,@PathVariable long id) {
        notices.read(instructor.owner(auth),id);
    }
    @PostMapping("/learner/game-notifications/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void readLearner(Authentication auth,@PathVariable long id) {
        notices.read(learner.user(auth),id);
    }
    @PostMapping("/admin/maintenance-schedule")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void announce(Authentication auth, @RequestBody Schedule schedule) {
        notices.announce(accounts.idByEmail(auth.getName()),schedule.startsAt(),schedule.endsAt(),schedule.message(),schedule.eventId());
    }
}
