package edu.algoventure.service;

import com.fasterxml.jackson.core.type.TypeReference;
import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.dto.request.SubmitQuizRequest;
import edu.algoventure.dto.response.*;
import edu.algoventure.enums.QuizStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Quiz;
import edu.algoventure.model.QuizAttempt;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.ClassroomRepository;
import edu.algoventure.repository.QuizAttemptRepository;
import edu.algoventure.repository.QuizRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class QuizSessions {
    private final QuizRepository quizzes;
    private final QuizAttemptRepository attempts;
    private final AccountRepository accounts;
    private final ClassroomRepository classrooms;
    private final ObjectProvider<ClassroomLifecycle> lifecycle;
    private final PortalService portal;
    private final AchievementService achievements;
    private final GameDatabaseClock clock;
    private final JdbcTemplate jdbc;

    private record Session(String id, String quizId, String userId, String device, Instant start,
                           String presentation, String answers, long revision, Instant savedAt,
                           Instant receivedAt, String receivedReason) {}
    private record Cutoff(Instant at, String reason) {
        boolean reached(Instant now) { return at != null && !now.isBefore(at); }
    }
    private static final RowMapper<Session> ROW = (r, i) -> new Session(
            r.getString("id"), r.getString("quiz_id"), r.getString("user_id"), r.getString("device_id"),
            r.getTimestamp("started_at").toInstant(), r.getString("presentation"),
            r.getString("answers"), r.getLong("revision"), ClassroomResults.time(r,"saved_at"),
            ClassroomResults.time(r,"received_at"),r.getString("received_reason"));

    private Quiz lock(String uid, String quizId) {
        accounts.lockById(uid).orElseThrow(ResourceNotFoundException::new);
        return lockWork(uid, quizId);
    }

    private Quiz lockWork(String uid, String quizId) {
        classrooms.lockForQuiz(quizId, uid).orElseThrow(ResourceNotFoundException::new);
        return quizzes.lockForSubmission(quizId, uid).filter(q -> q.getStatus() != QuizStatus.DRAFT)
                .orElseThrow(ResourceNotFoundException::new);
    }

    private void requireOpen(Quiz quiz, String uid) {
        if (quiz.getStatus() != QuizStatus.PUBLISHED || quiz.getArchivedAt() != null)
            throw ApplicationException.resourceConflict("Quiz đã đóng hoặc lưu trữ.");
        lifecycle.getObject().requireOpen(quiz.getClassId(), quiz.getId(), uid);
    }

    private Optional<Session> active(String quizId, String uid) {
        return jdbc.query("""
                SELECT * FROM quiz_sessions
                 WHERE quiz_id=? AND user_id=? AND ended_at IS NULL FOR UPDATE
                """, ROW, quizId, uid).stream().findFirst();
    }

    private List<QuizQuestionResponse> questions(Quiz quiz) {
        return portal.decode(quiz.getQuestions(), new TypeReference<>() {});
    }

    private Cutoff cutoff(Quiz quiz, String uid, Instant start, Instant now) {
        var lifecycle = this.lifecycle.getObject();
        var due = lifecycle.cutoff(quiz.getId(), uid,
                ClassroomDeadline.cutoff(quiz.getDue(), quiz.getDueTime()));
        if (quiz.getDurationMinutes() != null) {
            var nominal = start.plus(quiz.getDurationMinutes(), ChronoUnit.MINUTES);
            var timeout = nominal.plus(lifecycle.pausedTime(quiz.getClassId(), null, start, now, nominal));
            if (due == null || timeout.isBefore(due)) return new Cutoff(timeout, "TIMEOUT");
        }
        return new Cutoff(due, "DEADLINE");
    }

    private static Timestamp instant(Instant time) {
        return time == null ? null : Timestamp.from(time);
    }

    public QuizSessionResponse start(String uid, String quizId, String device) {
        var quiz = lock(uid, quizId);
        requireOpen(quiz, uid);
        var now = clock.now();
        var open = active(quizId, uid);
        if (open.isPresent()) {
            var session = open.get();
            var stop = cutoff(quiz, uid, session.start(), now);
            return resume(quiz, session, device, now, stop);
        }
        // An ended session is independent proof that the attempt was used even if
        // its graded result is temporarily unavailable. Only INS may issue a replacement.
        if (!lifecycle.getObject().hasReplacement(quizId, uid) &&
                (attempts.existsByUserIdAndQuizId(uid, quizId) || Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM quiz_sessions WHERE quiz_id=? AND user_id=?)",
                        Boolean.class, quizId, uid))))
            throw ApplicationException.resourceConflict("Bạn đã sử dụng lượt làm quiz.");
        var stop = cutoff(quiz, uid, now, now);
        if (stop.reached(now)) throw ApplicationException.resourceConflict("Quiz đã hết hạn.");
        var questions = questions(quiz);
        if (questions.isEmpty()) throw ApplicationException.resourceConflict("Quiz thiếu dữ liệu câu hỏi.");
        var s = new Session(portal.id(), quizId, uid, device, now, portal.encode(QuizPaper.shuffled(questions)),
                portal.encode(QuizPaper.normalize(questions, List.of())), 0, null, null, null);
        jdbc.update("""
                INSERT INTO quiz_sessions(id, quiz_id, user_id, device_id, started_at, next_check_at, presentation, answers)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, s.id(), quizId, uid, device, instant(now), instant(stop.at()), s.presentation(), s.answers());
        return working(s, now, stop);
    }

    private QuizSessionResponse working(Session session, Instant now, Cutoff stop) {
        List<LearnerQuestionResponse> paper = portal.decode(session.presentation(), new TypeReference<>() {});
        List<QuizSubmissionAnswerResponse> answers = portal.decode(session.answers(), new TypeReference<>() {});
        // The saved snapshot uses the author's order for comparison. Return only the shuffled order and IDs.
        var selections = new HashMap<String, List<String>>();
        for (var answer : answers) selections.put(answer.getQuestionId(), answer.getSelectedOptionIds());
        var shown = paper.stream().map(question -> {
            var selected = selections.getOrDefault(question.getId(), List.of());
            return new QuizSubmissionAnswerResponse(question.getId(), null,
                    question.getOptionIds().stream().filter(selected::contains).toList());
        }).toList();
        return new QuizSessionResponse(session.id(), session.start(), stop.at(), now, session.savedAt(), session.revision(),
                paper, shown, null);
    }

    private QuizSessionResponse settled(String clientId, Instant now, QuizSubmissionResponse result) {
        return new QuizSessionResponse(clientId, null, null, now, null, 0, List.of(), List.of(), result);
    }

    private QuizSessionResponse resume(Quiz quiz, Session s, String device, Instant now, Cutoff stop) {
        if (s.receivedAt() != null)
            return settled(s.id(), now, finish(quiz, s, s.receivedAt(), s.receivedReason()));
        if (stop.reached(now))
            return settled(s.id(), now, finish(quiz, s, stop.at(), stop.reason()));
        if (!s.device().equals(device))
            return settled(s.id(), now, finish(quiz, s, now, "DEVICE_CHANGED"));
        return working(s, now, stop);
    }

    public QuizSessionResponse saveDraft(String uid, String quizId, SubmitQuizRequest payload) {
        return edit(uid, quizId, payload, false);
    }

    /**
     * Commit the validated hand-in before waiting on the player writer. A close, expiry
     * or retry can now settle the very same snapshot, including after a process restart.
     * The class and session locks protect membership, deadline changes and revisions.
     */
    public void receive(String uid, String quizId, SubmitQuizRequest payload) {
        Instant at = clock.now();
        var quiz = lockWork(uid, quizId);
        var s = active(quizId, uid).orElse(null);
        if (s == null || s.receivedAt() != null || !s.id().equals(payload.getClientAttemptId().toString())
                || !s.device().equals(payload.getDeviceId())) return;
        requireOpen(quiz, uid);
        if (cutoff(quiz, uid, s.start(), at).reached(at)) return;
        String answers = validatedAnswers(quiz, s, payload);
        jdbc.update("""
                UPDATE quiz_sessions SET answers=?,revision=?,saved_at=?,received_at=?,received_reason=?,next_check_at=?
                WHERE id=? AND ended_at IS NULL AND received_at IS NULL
                """, answers, payload.getRevision(), instant(at), instant(at),
                payload.isAbandon() ? "ABANDONED" : "SUBMITTED", instant(at), s.id());
    }

    private String validatedAnswers(Quiz quiz, Session s, SubmitQuizRequest payload) {
        if (payload.getRevision() < s.revision())
            throw ApplicationException.resourceConflict("Bản nháp đã thay đổi. Hãy mở lại lượt để xem bản mới nhất.");
        String answers = portal.encode(QuizPaper.normalize(questions(quiz), payload.getAnswers()));
        if (payload.getRevision() == s.revision() && !answers.equals(s.answers()))
            throw ApplicationException.resourceConflict("Phiên bản câu trả lời không khớp bản nháp đã lưu.");
        return answers;
    }

    public QuizSubmissionResponse submit(String uid, String quizId, SubmitQuizRequest payload) {
        return edit(uid, quizId, payload, true).submission();
    }

    private QuizSessionResponse edit(String uid, String quizId, SubmitQuizRequest payload, boolean submit) {
        // Stamp a complete request before waiting for another edit or grading work.
        Instant now = clock.now();
        var quiz = submit ? lock(uid, quizId) : lockWork(uid, quizId);
        String key = payload.getClientAttemptId().toString();
        // A concurrent draft or expiry may finish while the session row is locked.
        // Read the committed receipt only after that writer has released the row.
        var open = active(quizId, uid);
        var previous = attempts.findByUserIdAndClientId(uid, key);
        if (previous.isPresent()) {
            if (!quizId.equals(previous.get().getQuizId())) throw new ResourceNotFoundException();
            return settled(key, now, visible(quiz, previous.get()));
        }
        var session = open.filter(s -> key.equals(s.id()))
                .orElseThrow(() -> ApplicationException.resourceConflict("Hãy mở đúng lượt quiz đang làm."));
        if (session.receivedAt() != null)
            return settled(key, now, finish(quiz, session, session.receivedAt(), session.receivedReason()));
        requireOpen(quiz, uid);
        var stop = cutoff(quiz, uid, session.start(), now);
        if (stop.reached(now) || !payload.getDeviceId().equals(session.device()))
            return resume(quiz, session, payload.getDeviceId(), now, stop);
        long revision = payload.getRevision();
        if (!submit && revision < session.revision()) return working(session, now, stop);
        String answers = validatedAnswers(quiz, session, payload);
        if (revision > session.revision()) {
            jdbc.update("UPDATE quiz_sessions SET answers=?, revision=?, saved_at=?, next_check_at=? WHERE id=?",
                    answers, revision, instant(now), instant(stop.at()), key);
            session = new Session(key, quizId, uid, session.device(), session.start(),
                    session.presentation(), answers, revision, now, null, null);
        }
        if (!submit) return working(session, now, stop);
        return settled(key, now, finish(quiz, session, now, payload.isAbandon() ? "ABANDONED" : "SUBMITTED"));
    }

    private void markEnded(Session session, Instant at, String reason) {
        jdbc.update("UPDATE quiz_sessions SET ended_at=?, end_reason=?, next_check_at=NULL WHERE id=? AND ended_at IS NULL",
                instant(at), reason, session.id());
    }

    /** Called only for a locked active session. The receipt, end marker and notification commit together. */
    private QuizSubmissionResponse finish(Quiz quiz, Session s, Instant at, String reason) {
        if (s.receivedAt() != null) {
            at = s.receivedAt();
            reason = s.receivedReason();
        }
        var result = QuizPaper.grade(portal.id(), quiz.getId(), at.toString(), reason, questions(quiz),
                portal.decode(s.answers(), new TypeReference<>() {}));
        String receipt = portal.encode(result);
        jdbc.update("""
                UPDATE quiz_sessions SET ended_at=?, end_reason=?, next_check_at=NULL,
                       receipt_id=?, receipt_score=?, receipt_result=?
                WHERE id=? AND ended_at IS NULL
                """, instant(at), reason, result.getId(), result.getScorePercent(), receipt, s.id());
        attempts.saveAndFlush(new QuizAttempt(result.getId(), s.userId(), quiz.getId(), s.id(),
                at.atOffset(ZoneOffset.UTC), receipt, result.getScorePercent()));
        var lifecycle = this.lifecycle.getObject();
        if (lifecycle.hasReplacement(quiz.getId(), s.userId()))
            lifecycle.consumeReplacement(quiz.getId(), s.userId());
        lifecycle.quizCompleted(quiz.getClassId(), quiz.getId(), s.userId(), quiz.getTitle(), result.getScore(), reason);
        achievements.submittedQuiz(s.userId(), result.getCorrectCount() == result.getTotal());
        return result.visible(false, false);
    }

    public QuizSubmissionResponse visible(Quiz quiz, QuizAttempt attempt) {
        boolean canceled = lifecycle.getObject().canceled(quiz.getId());
        boolean review = !canceled && quiz.isAnswersPublished() && quiz.getStatus() == QuizStatus.CLOSED;
        QuizSubmissionResponse saved;
        try {
            saved = portal.decode(attempt.getResult(), QuizSubmissionResponse.class);
        } catch (IllegalStateException unreadable) {
            saved = null;
        }
        // Older rows may hold only a numeric grade. Preserve that grade and the actual submit time,
        // but never invent an answer from a missing or inconsistent snapshot.
        if (saved == null || (saved.getId() != null && !attempt.getId().equals(saved.getId()))
                || (saved.getAssignmentId() != null && !quiz.getId().equals(saved.getAssignmentId()))) {
            saved = new QuizSubmissionResponse(attempt.getId(), quiz.getId(), attempt.getSubmittedAt().toInstant().toString(),
                    List.of(), null, 0, attempt.getScore(), null, null, null, null);
        }
        boolean points = QuizReceipt.consistent(saved.getEarnedPoints(), saved.getMaxPoints(), attempt.getScore());
        List<QuizSubmissionAnswerResponse> answers = review && saved.getAnswers() != null
                ? saved.getAnswers() : List.of();
        if (answers.stream().anyMatch(a -> a == null || a.getSelectedOptionIds() == null))
            answers = QuizPaper.legacyAnswers(questions(quiz), answers);
        var receipt = new QuizSubmissionResponse(attempt.getId(), quiz.getId(), attempt.getSubmittedAt().toInstant().toString(),
                answers, saved.getCorrectCount(), saved.getTotal(), attempt.getScore(),
                points ? saved.getEarnedPoints() : null, points ? saved.getMaxPoints() : null, null, saved.getReason());
        return receipt.visible(review, canceled);
    }

    public List<LearnerQuestionResponse> review(Quiz quiz, String uid) {
        if (!quiz.isAnswersPublished() || quiz.getStatus() != QuizStatus.CLOSED
                || lifecycle.getObject().canceled(quiz.getId())) return List.of();
        var presentation = jdbc.query("""
                SELECT s.presentation FROM quiz_sessions s JOIN quiz_recorded_attempts a
                  ON a.user_id=s.user_id AND a.client_id=s.id AND a.quiz_id=s.quiz_id
                 WHERE s.quiz_id=? AND s.user_id=?
                 ORDER BY a.submitted_at DESC, a.id DESC LIMIT 1
                """, (r, i) -> r.getString(1), quiz.getId(), uid);
        return QuizPaper.review(questions(quiz), presentation.isEmpty() ? List.of() :
                portal.decode(presentation.getFirst(), new TypeReference<>() {}));
    }

    @Transactional(readOnly = true)
    public boolean started(String quizId, String uid) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM quiz_sessions WHERE quiz_id=? AND user_id=? AND ended_at IS NULL)",
                Boolean.class, quizId, uid));
    }

    @Transactional(readOnly = true)
    public Map<String, Instant> activeStarts(String classId, String uid) {
        var starts = new HashMap<String, Instant>();
        jdbc.query("""
                SELECT s.quiz_id, s.started_at FROM quiz_sessions s JOIN quizzes q ON q.id=s.quiz_id
                WHERE q.class_id=? AND s.user_id=? AND s.ended_at IS NULL
                """, row -> { starts.put(row.getString(1), row.getTimestamp(2).toInstant()); }, classId, uid);
        return starts;
    }

    @Transactional(readOnly = true)
    public Instant expiresAt(Quiz quiz, String uid, Instant start) {
        return cutoff(quiz, uid, start, clock.now()).at();
    }

    record PendingGrade(String work, String user, Instant at, String reason, double score, String outcome) {}

    /** Read-only views must agree with expiry even while the worker is catching up.
     * Only load the paper for sessions that could be due. The worker owns the receipt. */
    List<PendingGrade> pendingGrades(String cid, String uid, Instant now) {
        var rows = jdbc.query("""
                SELECT s.* FROM quiz_sessions s JOIN quizzes q ON q.id=s.quiz_id
                LEFT JOIN classroom_rights r ON (r.work_id,r.user_id)=(s.quiz_id,s.user_id)
                WHERE q.class_id=? AND s.ended_at IS NULL AND (?::varchar IS NULL OR s.user_id=?)
                  AND (s.received_at IS NOT NULL OR s.started_at+q.duration_minutes*interval '1 minute'<=?
                  OR greatest(r.deadline,(CASE WHEN q.due_time IS NULL THEN (q.due+1)::timestamp
                           ELSE q.due+q.due_time END) AT TIME ZONE 'Asia/Ho_Chi_Minh')<=?)
                """, ROW, cid, uid, uid, instant(now), instant(now));
        var grades = new java.util.ArrayList<PendingGrade>();
        for (var s : rows) {
            var quiz = quizzes.findById(s.quizId()).orElseThrow(ResourceNotFoundException::new);
            var stop = s.receivedAt() != null ? new Cutoff(s.receivedAt(), s.receivedReason())
                    : cutoff(quiz, s.userId(), s.start(), now);
            if (!stop.reached(now)) continue;
            var result = QuizPaper.grade(s.id(), quiz.getId(), stop.at().toString(), stop.reason(), questions(quiz),
                    portal.decode(s.answers(), new TypeReference<>() {}));
            String outcome = null;
            if (result.getEarnedPoints() == 0)
                outcome = result.getAnswers().stream().anyMatch(a -> !a.getSelectedOptionIds().isEmpty())
                        ? "NO_CORRECT_ANSWER" : "BLANK_PAPER";
            grades.add(new PendingGrade(s.quizId(), s.userId(), stop.at(), stop.reason(),
                    result.getEarnedPoints()*100.0/result.getMaxPoints(),outcome));
        }
        return grades;
    }

    /** Caller holds the class/work lock. Removal, cancellation and replacement never grade a draft. */
    public void end(String classId, String workId, String userId, String reason, boolean submit) {
        var now = clock.now();
        for (var s : selectSessions(classId, workId, userId)) {
            if (submit) {
                var quiz = quizzes.findById(s.quizId()).orElseThrow(ResourceNotFoundException::new);
                var stop = cutoff(quiz, s.userId(), s.start(), now);
                if (stop.reached(now)) finish(quiz, s, stop.at(), stop.reason());
                else finish(quiz, s, now, reason);
            } else markEnded(s, now, reason);
        }
    }

    private List<Session> selectSessions(String classId, String workId, String userId) {
        return jdbc.query("""
                SELECT s.* FROM quiz_sessions s JOIN quizzes q ON q.id=s.quiz_id
                 WHERE q.class_id=? AND s.ended_at IS NULL
                   AND s.quiz_id=COALESCE(?, s.quiz_id) AND s.user_id=COALESCE(?, s.user_id)
                 ORDER BY s.quiz_id, s.user_id FOR UPDATE OF s
                """, ROW, classId, workId, userId);
    }

    /** Resolve deadlines under the same lock as a class-level close, cancellation or export. */
    public void expireDue(String classId, String workId) {
        expireDue(classId, workId, null);
    }

    public void expireDue(String classId, String workId, String uid) {
        // Repair primary storage while the caller holds the classroom lock.
        jdbc.update("""
                INSERT INTO quiz_attempts(id,user_id,quiz_id,client_id,submitted_at,result,score)
                SELECT a.* FROM quiz_restorable_attempts a JOIN classroom_work w ON w.quiz_id=a.quiz_id
                WHERE w.class_id=? AND a.quiz_id=coalesce(?,a.quiz_id) AND a.user_id=coalesce(?,a.user_id)
                ON CONFLICT DO NOTHING
                """, classId, workId, uid);
        for (var s : selectSessions(classId, workId, uid))
            settleDue(quizzes.findById(s.quizId()).orElseThrow(ResourceNotFoundException::new), s);
    }

    public void expireFor(String uid, String quizId) {
        if (!started(quizId, uid)) return;
        var quiz = lock(uid, quizId);
        active(quizId, uid).ifPresent(s -> settleDue(quiz, s));
    }

    private void settleDue(Quiz quiz, Session s) {
        if (lifecycle.getObject().canceled(quiz.getId())) {
            markEnded(s, clock.now(), "CANCELED");
            return;
        }
        var now = clock.now();
        var stop = cutoff(quiz, s.userId(), s.start(), now);
        if (s.receivedAt() != null || stop.reached(now)) finish(quiz, s, stop.at(), stop.reason());
        else jdbc.update("UPDATE quiz_sessions SET next_check_at=? WHERE id=? AND next_check_at IS DISTINCT FROM ?",
                instant(stop.at()), s.id(), instant(stop.at()));
    }
}
