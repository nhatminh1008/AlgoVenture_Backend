package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.ClassroomLevel;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.model.AcceptedAttempt;
import edu.algoventure.model.AcceptedAttemptId;
import edu.algoventure.model.CompletionRecord;
import edu.algoventure.model.LearningAttemptId;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.repository.CompletionRecordRepository;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AssignmentService;
import edu.algoventure.service.ClassroomService;
import edu.algoventure.service.LessonCompletionService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@Import(PersistenceFixture.class)
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class ConsolidatedCompletionIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired PersistenceFixture fixtures;
  @Autowired AccountService accounts;
  @Autowired ClassroomService classrooms;
  @Autowired AssignmentService assignments;
  @Autowired CompletionRecordRepository completions;
  @Autowired AcceptedAttemptRepository accepted;
  @Autowired LearningAttemptRepository telemetry;
  @Autowired LessonCompletionService completionService;

  @Test void scopeAndSourceFlagsPreserveAwardsAndProgressOnlyHistory() throws Exception {
    String uid = learner("scoped-awards"), assignment = assignment("Scoped awards");
    Instant mapTime = Instant.parse("2026-01-01T01:02:03.123456Z");
    Instant progressTime = Instant.parse("2026-01-02T01:02:03.654321Z");
    completions.save(new CompletionRecord(UUID.randomUUID().toString(), uid, "bubble", 1, mapTime));
    completions.save(CompletionRecord.assignment(UUID.randomUUID().toString(), assignment, uid, "bubble", mapTime.plusSeconds(10)));
    String progressId = UUID.randomUUID().toString();
    fixtures.update("""
        INSERT INTO completion_records(id,user_id,lesson_id,stage,assignment_id,completed_at,award_recorded,
          progress_recorded,progress_status,progress_completed_at)
        VALUES (?,?,?,1,?,NULL,FALSE,TRUE,'completed',?)
        """, progressId, uid, "selection", assignment, progressTime);
    assertEquals(List.of("bubble"), completions.findAllByUserIdOrderByLessonIdAscStageAsc(uid)
        .stream().map(CompletionRecord::getLessonId).toList());
    assertEquals(1, completions.findAllByAssignmentIdAndUserId(assignment, uid).size());
    var progressOnly = completions.findById(progressId).orElseThrow();
    assertFalse(progressOnly.isAwardRecorded());
    assertNull(progressOnly.getCompletedAt());
    assertEquals(progressTime, progressOnly.getProgressCompletedAt());
    Instant acceptedTime = Instant.parse("2026-02-03T04:05:06.111222Z");
    progressOnly.recordAssignmentAward(acceptedTime);
    completions.flush();
    assertEquals(acceptedTime, progressOnly.getCompletedAt());
    assertEquals(progressTime, progressOnly.getProgressCompletedAt());
    assertEquals(2, completions.findAllByAssignmentIdAndUserId(assignment, uid).size());
    assertEquals(1, completions.findAllByUserIdOrderByLessonIdAscStageAsc(uid).size());
  }

  @Test void receiptOnlyEntriesDoNotEnterPracticeHistoryAndOriginalHistoryIdBreaksTies() throws Exception {
    String uid = learner("ledger-history"), assignment = assignment("Ledger history");
    Instant at = Instant.parse("2026-02-03T04:05:06.123456Z");
    String low = "10000000-0000-0000-0000-000000000001", high = "10000000-0000-0000-0000-000000000002";
    String first = UUID.randomUUID().toString(), second = UUID.randomUUID().toString(), custom = UUID.randomUUID().toString();
    accepted.save(new AcceptedAttempt(uid, first, "bubble", 1, null, false, low, at, "legacy_practice"));
    accepted.save(AcceptedAttempt.accepted(uid, second, "matrix", 1, null, high, at, null));
    accepted.save(AcceptedAttempt.accepted(uid, custom, "bubble", 1, assignment, null, null, null));
    accepted.flush();
    var history = accepted.findTop50ByUserIdAndAssignmentIdIsNullAndPracticeEventIdIsNotNullOrderByCompletedAtDescPracticeEventIdDesc(uid);
    assertEquals(List.of(high, low), history.stream().map(AcceptedAttempt::getPracticeEventId).toList());
    assertTrue(history.stream().allMatch(row -> at.equals(row.getCompletedAt())));
    var receipt = accepted.findById(new AcceptedAttemptId(uid, custom)).orElseThrow();
    assertTrue(receipt.isReceiptRecorded());
    assertNull(receipt.getPracticeEventId());
    assertNull(receipt.getCompletedAt());
    assertFalse(telemetry.existsById(new LearningAttemptId(uid, second)));
    assertFalse(telemetry.existsById(new LearningAttemptId(uid, custom)));
  }

  @Test void retryUsesAuthoritativeReceiptContextButDoesNotInventLegacyAssignmentProvenance() throws Exception {
    String uid = learner("ledger-retry"), legacy = UUID.randomUUID().toString(), known = UUID.randomUUID().toString();
    Instant at = Instant.parse("2026-02-03T04:05:06Z");
    accepted.save(new AcceptedAttempt(uid, legacy, "matrix", 1, null, false, UUID.randomUUID().toString(), at, "legacy_practice"));
    accepted.save(AcceptedAttempt.accepted(uid, known, "matrix", 1, null, UUID.randomUUID().toString(), at, null));
    accepted.flush();
    String unknownAssignment = UUID.randomUUID().toString();
    assertDoesNotThrow(() -> completionService.complete(uid, new CompleteLessonRequest(UUID.fromString(legacy), "matrix", 1, unknownAssignment, null)));
    assertThrows(ApplicationException.class, () -> completionService.complete(uid,
        new CompleteLessonRequest(UUID.fromString(known), "matrix", 1, unknownAssignment, null)));
    assertThrows(ApplicationException.class, () -> completionService.complete(uid,
        new CompleteLessonRequest(UUID.fromString(legacy), "matrix", 2, null, null)));
    var unchanged = accepted.findById(new AcceptedAttemptId(uid, legacy)).orElseThrow();
    assertFalse(unchanged.isReceiptRecorded());
    assertNull(unchanged.getAssignmentId());
    assertEquals("legacy_practice", unchanged.getProvenance());
    assertEquals(2, fixtures.scalar("SELECT count(*) FROM accepted_attempts WHERE user_id=? AND practice_event_id IS NOT NULL",
        Integer.class, uid));
  }

  private String learner(String name) throws Exception {
    String email = name + "@example.test";
    mvc.perform(post("/api/game/auth/register").contentType("application/json")
        .content(json.writeValueAsString(Map.of("email", email, "password", "Learner@12345", "fullName", "Ledger Learner"))))
        .andExpect(status().isCreated());
    return accounts.byEmail(email).id();
  }

  private String assignment(String title) {
    String owner = accounts.byEmail("instructor@algoventure.edu").id();
    var classroom = classrooms.save(owner, null, new SaveClassroomRequest(title, "", ClassroomLevel.BASIC));
    return assignments.save(owner, null, new SaveAssignmentRequest(classroom.getId(), title, "", AssignmentStatus.ACTIVE,
        LocalDate.now().plusDays(1), List.of("bubble", "selection"))).getId();
  }
}
