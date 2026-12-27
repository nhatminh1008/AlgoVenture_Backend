package edu.algoventure;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.dto.response.LessonAttemptScore;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.ClassroomLevel;
import edu.algoventure.enums.QuizStatus;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.model.AcceptedAttempt;
import edu.algoventure.model.Assignment;
import edu.algoventure.model.AssignmentTemplate;
import edu.algoventure.model.Classroom;
import edu.algoventure.model.CompletionRecord;
import edu.algoventure.model.Enrollment;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.model.LearningAttempt;
import edu.algoventure.model.LearningInteraction;
import edu.algoventure.model.Quiz;
import edu.algoventure.model.QuizAttempt;
import edu.algoventure.service.AccountService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PersistenceFixture.class)
@Transactional
class InstructorProgressIntegrationTest {
    private static final String INSTRUCTOR = "instructor@algoventure.edu";
    private static final String OTHER_INSTRUCTOR = "other-progress@algoventure.edu";
    private static final LocalDate PAST_DUE = LocalDate.of(2020, 1, 1);
    private static final OffsetDateTime FIRST = OffsetDateTime.parse("2020-01-01T03:00:00Z");
    private static final OffsetDateTime LATEST = FIRST.plusHours(1);
    private static final String QUESTIONS = """
            [{"id":"q1","prompt":"First question","options":[{"id":"a","text":"A"},{"id":"b","text":"B"}],"correctOptionId":"a","points":3},
             {"id":"q2","prompt":"Second question","options":[{"id":"c","text":"C"},{"id":"d","text":"D"}],"correctOptionId":"c","points":1},
             {"id":"q3","prompt":"Third question","options":[{"id":"e","text":"E"},{"id":"f","text":"F"}],"correctOptionId":"e","points":1}]
            """;
    private static final String ANSWERS = """
            {"answers":[{"questionId":"q3","selectedIndex":1},{"questionId":"q1","selectedIndex":0},
                        {"questionId":"q2","selectedIndex":null}],"total":3,"correctCount":1}
            """;

    @Autowired EntityManager em;
    @Autowired PersistenceFixture fixtures;
    @Autowired AccountService accounts;
    @Autowired MockMvc mvc;
    @Autowired PasswordEncoder passwords;
    @Autowired ObjectMapper json;
    private MockHttpSession session;

    private void practiceScore(String userId, String assignmentId, String lessonId, Instant completedAt,
            int score, Integer timeScore) {
        String attemptId = id();
        String practiceEventId = assignmentId == null ? id() : null;
        em.persist(AcceptedAttempt.accepted(userId, attemptId, lessonId, 1, assignmentId, practiceEventId,
                completedAt, new LessonAttemptScore(attemptId, null, 1, 0, score, 3, timeScore)));
    }

    @Test
    void studentReportFiltersRecipientsWithoutLoadingTheirRosters() throws Exception {
        session = login(INSTRUCTOR, "Instructor@Test123");
        String owner = accounts.byEmail(INSTRUCTOR).id();
        String room = classroom(owner, "Selective delivery");
        String first = createAccount("scoped-first@example.test", UserRole.LEARNER);
        String second = createAccount("scoped-second@example.test", UserRole.LEARNER);
        String enrollment = enroll(room, first);
        enroll(room, second);
        String included = quiz(room, "Closed", QuizStatus.CLOSED, PAST_DUE);
        String other = quiz(room, "Other", QuizStatus.PUBLISHED, PAST_DUE);
        em.find(Quiz.class, included).setPublicationRecipients(List.of(first, second), UUID.randomUUID(), json.writeValueAsString(List.of(first, second)));
        em.find(Quiz.class, other).setPublicationRecipients(List.of(second), UUID.randomUUID(), json.writeValueAsString(List.of(second)));
        em.flush();
        em.clear();
        report(student(room, enrollment) + "/progress").andExpect(status().isOk())
                .andExpect(jsonPath("$.quizzes.length()").value(1))
                .andExpect(jsonPath("$.quizzes[0].id").value(included))
                .andExpect(jsonPath("$.overdueQuizzes").value(0));
        org.junit.jupiter.api.Assertions.assertFalse(org.hibernate.Hibernate.isInitialized(
                em.find(Quiz.class, included).getRecipientUserIds()));
    }

    @Test
    void countsOverduePracticeItemsPerStudentUsingReportedStatuses() throws Exception {
        session = login(INSTRUCTOR, "Instructor@Test123");
        String owner = accounts.byEmail(INSTRUCTOR).id();
        String first = createAccount("overdue-first@algoventure.edu", UserRole.LEARNER);
        String second = createAccount("overdue-second@algoventure.edu", UserRole.LEARNER);
        String classId = classroom(owner, "Overdue practice");
        String firstEnrollment = enroll(classId, first);
        String secondEnrollment = enroll(classId, second);
        var set = assignment(classId, owner, "Overdue set", AssignmentStatus.ACTIVE, first, PAST_DUE,
                "[\"bubble\",\"insertion\",\"selection\",\"merge\"]");
        set.updateDraft(AssignmentStatus.ACTIVE, PAST_DUE, List.of(first, second));
        em.persist(CompletionRecord.assignment(id(), set.getId(), first, "bubble", FIRST.toInstant()));
        var attempt = new LearningAttempt(first, id(), "insertion",
                json.writeValueAsString(Map.of("assignmentId", set.getId(), "source", "classroom")), FIRST.toInstant());
        attempt.acknowledge(AttemptStatus.TIMED_OUT, 1, null);
        em.persist(attempt);
        quiz(classId, "Overdue quiz", QuizStatus.PUBLISHED, PAST_DUE);
        em.flush();

        report("/state").andExpect(status().isOk())
                .andExpect(jsonPath("$.students[?(@.id == '%s')].overduePracticeItems", firstEnrollment).value(contains(2)))
                .andExpect(jsonPath("$.students[?(@.id == '%s')].overduePracticeItems", secondEnrollment).value(contains(4)))
                .andExpect(jsonPath("$.students[?(@.id == '%s')].overdueQuizzes", firstEnrollment).value(contains(1)));
        report(student(classId, firstEnrollment) + "/progress").andExpect(status().isOk())
                .andExpect(jsonPath("$.assignmentItems['%s'][0].status", set.getId()).value("COMPLETED"))
                .andExpect(jsonPath("$.assignmentItems['%s'][1].status", set.getId()).value("TIMED_OUT"))
                .andExpect(jsonPath("$.assignmentItems['%s'][2].status", set.getId()).value("NOT_STARTED"))
                .andExpect(jsonPath("$.assignmentItems['%s'][3].status", set.getId()).value("NOT_STARTED"));
    }

    @Test
    void reportsUseRecipientsEnrollmentScopeAndSavedQuizEvidence() throws Exception {
        session = login(INSTRUCTOR, "Instructor@Test123");
        String owner = accounts.byEmail(INSTRUCTOR).id();
        String userId = createAccount("report-first@algoventure.edu", UserRole.LEARNER);
        String namesake = createAccount("report-second@algoventure.edu", UserRole.LEARNER);
        String outsider = createAccount(OTHER_INSTRUCTOR, UserRole.INSTRUCTOR);
        String first = classroom(owner, "Progress A");
        String second = classroom(owner, "Progress B");
        String foreign = classroom(outsider, "Foreign");
        String enrollment = enroll(first, userId);
        String otherEnrollment = enroll(first, namesake);
        String secondEnrollment = enroll(second, userId);
        String foreignEnrollment = enroll(foreign, userId);
        var selective = assignment(first, owner, "A selective", AssignmentStatus.ACTIVE, userId);
        var secondDelivery = new Assignment(id(), second, selective.getAssignmentTemplate(),
                AssignmentStatus.ACTIVE, PAST_DUE, List.of(userId), null);
        em.persist(secondDelivery);
        var closed = assignment(first, owner, "B closed", AssignmentStatus.CLOSED, userId);
        var archived = assignment(first, owner, "C archived", AssignmentStatus.ACTIVE, userId);
        archived.archive(LATEST);
        var draft = assignment(first, owner, "D draft", AssignmentStatus.DRAFT, userId);
        var outsideAssignment = assignment(second, owner, "Other practice", AssignmentStatus.ACTIVE, userId);
        em.persist(CompletionRecord.assignment(id(), closed.getId(), userId, "bubble", FIRST.toInstant()));
        em.persist(CompletionRecord.assignment(id(), archived.getId(), userId, "bubble", LATEST.toInstant()));
        practiceScore(userId, closed.getId(), "bubble", FIRST.toInstant(), 450, 906);
        practiceScore(userId, closed.getId(), "bubble", LATEST.toInstant(), 950, 800);
        practiceScore(namesake, closed.getId(), "bubble", LATEST.toInstant(), 999, 999);
        practiceScore(userId, null, "bubble", LATEST.toInstant(), 1000, 1000);
        practiceScore(userId, selective.getId(), "bubble", FIRST.toInstant(), 0, null);
        practiceScore(userId, selective.getId(), "selection", FIRST.toInstant(), 720, 720);

        String gradedQuiz = quiz(first, "A quiz", QuizStatus.PUBLISHED, PAST_DUE);
        // IDs enforce deterministic ordering when two attempts have the same timestamp.
        String older = "test-attempt-01";
        String newer = "test-attempt-02";
        em.persist(new QuizAttempt(older, userId, gradedQuiz, id(), LATEST, "{}", 80));
        em.persist(new QuizAttempt(newer, userId, gradedQuiz, id(), LATEST, ANSWERS, 60));
        String foreignAttempt = id();
        em.persist(new QuizAttempt(foreignAttempt, namesake, gradedQuiz, id(), FIRST, "{}", 0));
        String withoutDue = quiz(first, "No deadline", QuizStatus.PUBLISHED, null);
        String closedQuiz = quiz(first, "Closed", QuizStatus.CLOSED, PAST_DUE);
        em.persist(new QuizAttempt(id(), userId, closedQuiz, id(), FIRST, "{}", 80));
        String missingQuiz = quiz(first, "Overdue", QuizStatus.PUBLISHED, PAST_DUE);
        var futureDue = LocalDate.of(2099, 1, 1);
        quiz(first, "Upcoming", QuizStatus.PUBLISHED, futureDue);
        String archivedQuiz = quiz(first, "Archived", QuizStatus.PUBLISHED, PAST_DUE);
        em.find(Quiz.class, archivedQuiz).archive(LATEST);
        String otherQuiz = quiz(second, "Other class quiz", QuizStatus.PUBLISHED, null);
        em.persist(new QuizAttempt(id(), userId, otherQuiz, id(), FIRST, "{}", 20));

        String gameplay = practice(userId, selective.getId(), "classroom", "minigame");
        practice(userId, selective.getId(), "classroom", "supplementary");
        practice(userId, selective.getId(), "free", "minigame");
        practice(userId, outsideAssignment.getId(), "classroom", "minigame");
        practice(namesake, selective.getId(), "classroom", "minigame");
        em.flush();
        move(userId, gameplay, 1, true, true);
        move(userId, gameplay, 2, true, false);
        move(userId, gameplay, 3, false, true);

        fixtures.update("""
                insert into completion_records(id,user_id,lesson_id,stage,assignment_id,award_recorded,
                    progress_recorded,progress_status,progress_completed_at)
                values (?,?,'bubble',1,?,false,true,'completed',?)
                """, id(), userId, selective.getId(), FIRST);

        String student = student(first, enrollment);
        String other = student(first, otherEnrollment);
        String history = student + "/quizzes/" + gradedQuiz;
        report("/state").andExpect(status().isOk())
                .andExpect(jsonPath("$.students[?(@.id == '%s')].overdueAssignments", enrollment).value(contains(1)))
                .andExpect(jsonPath("$.students[?(@.id == '%s')].overdueQuizzes", enrollment).value(contains(1)))
                .andExpect(jsonPath("$.students[?(@.id == '%s')].nextDue", enrollment).value(contains(futureDue.toString())))
                .andExpect(jsonPath("$.students[?(@.id == '%s')].assignedLessons", otherEnrollment).value(contains(0)));
        report(student + "/progress").andExpect(status().isOk())
                .andExpect(jsonPath("$.student.email").value("report-first@algoventure.edu"))
                .andExpect(jsonPath("$.score").value(80))
                .andExpect(jsonPath("$.quizzesSubmitted").value(2))
                .andExpect(jsonPath("$.completedItems").value(3))
                .andExpect(jsonPath("$.assignedItems").value(6))
                .andExpect(jsonPath("$.overdueAssignments").value(1))
                .andExpect(jsonPath("$.overdueQuizzes").value(1))
                .andExpect(jsonPath("$.hasUnverifiedQuizHistory").value(true))
                .andExpect(jsonPath("$.assignments.length()").value(3))
                .andExpect(jsonPath("$.assignmentItems['%s'][0].lessonId", closed.getId()).value("bubble"))
                .andExpect(jsonPath("$.assignmentItems['%s'][0].completedAt", closed.getId()).value(FIRST.toInstant().toString()))
                .andExpect(jsonPath("$.assignmentItems['%s'][0].score", closed.getId()).value(906))
                .andExpect(jsonPath("$.assignmentItems['%s'][0].score", archived.getId()).isEmpty())
                .andExpect(jsonPath("$.assignmentItems['%s'][0].score", selective.getId()).value(0))
                .andExpect(jsonPath("$.assignmentItems['%s'][1].score", selective.getId()).value(720))
                .andExpect(jsonPath("$.assignmentItems['%s'][1].status", selective.getId()).value("GRADED"))
                .andExpect(jsonPath("$.assignmentItems['%s'][1].lessonId", closed.getId()).value("selection"))
                .andExpect(jsonPath("$.assignmentItems['%s'][1].completedAt", closed.getId()).isEmpty());
        report(other + "/progress").andExpect(status().isOk())
                .andExpect(jsonPath("$.score").value(0)).andExpect(jsonPath("$.quizzesSubmitted").value(1))
                .andExpect(jsonPath("$.assignments").isEmpty())
                .andExpect(jsonPath("$.assignmentItems").isEmpty());
        report(student(second, secondEnrollment) + "/progress").andExpect(status().isOk())
                .andExpect(jsonPath("$.className").value("Progress B")).andExpect(jsonPath("$.score").value(20));

        String deliveryResults = "/classes/" + first + "/assignments/" + selective.getId() + "/results";
        report(deliveryResults).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].student.enrollmentId").value(enrollment))
                .andExpect(jsonPath("$.items[0].assignment.completedItems").value(1))
                .andExpect(jsonPath("$.items[0].assignment.assignedItems").value(2))
                .andExpect(jsonPath("$.items[0].assignment.timing").value("OVERDUE"));
        report(deliveryResults + "?page=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items").isEmpty());
        report(deliveryResults + "?q=REPORT-FIRST").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
        report(deliveryResults + "?q=report-second").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        report("/classes/" + second + "/assignments/" + secondDelivery.getId() + "/results").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].student.enrollmentId").value(secondEnrollment))
                .andExpect(jsonPath("$.items[0].assignment.completedItems").value(0));
        report("/classes/" + first + "/assignments/" + secondDelivery.getId() + "/results").andExpect(status().isNotFound());
        report("/classes/" + first + "/assignments/" + draft.getId() + "/results").andExpect(status().isNotFound());
        report("/classes/" + foreign + "/assignments/" + selective.getId() + "/results").andExpect(status().isNotFound());
        mvc.perform(get("/api/instructor" + deliveryResults)
                .session(login("report-first@algoventure.edu", "Learner@Test123"))).andExpect(status().isForbidden());

        report(student + "/assignments/" + selective.getId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.assignment.cutoff").value("2020-01-01T17:00:00Z"))
                .andExpect(jsonPath("$.assignment.timing").value("OVERDUE"))
                .andExpect(jsonPath("$.items[0].completedAt").value(FIRST.toInstant().toString()))
                .andExpect(jsonPath("$.items[1].completedAt").isEmpty())
                .andExpect(jsonPath("$.practiceEvidence[0].minigameAttempts").value(1))
                .andExpect(jsonPath("$.practiceEvidence[0].supplementaryAttempts").value(1))
                .andExpect(jsonPath("$.practiceEvidence[0].latestReceivedAt").isNotEmpty())
                .andExpect(jsonPath("$.practiceEvidence[0].observations").value(2))
                .andExpect(jsonPath("$.practiceEvidence[0].correctFirstResponses").value(1));
        report("/classes/" + first + "/practice").andExpect(status().isOk())
                .andExpect(jsonPath("$.students[?(@.userId == '%s')].minigameAttempts", userId).value(contains(1)))
                .andExpect(jsonPath("$.students[?(@.userId == '%s')].minigameAttempts", namesake).value(contains(0)));
        report(student + "/assignments/" + closed.getId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].score").value(906))
                .andExpect(jsonPath("$.assignment.reception").value("CLOSED"))
                .andExpect(jsonPath("$.assignment.timing").value("NONE"));
        report(student + "/assignments/" + archived.getId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.assignment.reception").value("ARCHIVED"))
                .andExpect(jsonPath("$.items[0].completedAt").value(LATEST.toInstant().toString()));

        report(history).andExpect(status().isOk())
                .andExpect(jsonPath("$.quiz.statistics.submissions").value(2))
                .andExpect(jsonPath("$.quiz.statistics.latestScore").value(60))
                .andExpect(jsonPath("$.quiz.statistics.bestScore").value(80))
                .andExpect(jsonPath("$.quiz.statistics.bestPoints").value(4))
                .andExpect(jsonPath("$.quiz.maxPoints").value(5))
                .andExpect(jsonPath("$.quiz.statistics.latestSubmittedAt").value(LATEST.toInstant().toString()))
                .andExpect(jsonPath("$.attempts.items[0].id").value(newer))
                .andExpect(jsonPath("$.attempts.items[0].earnedPoints").value(3))
                .andExpect(jsonPath("$.attempts.items[1].id").value(older));
        report(history + "/attempts/" + newer).andExpect(status().isOk())
                .andExpect(jsonPath("$.attempt.score").value(60))
                .andExpect(jsonPath("$.attempt.earnedPoints").value(3))
                .andExpect(jsonPath("$.attempt.maxPoints").value(5))
                .andExpect(jsonPath("$.answers[0].outcome").value("CORRECT"))
                .andExpect(jsonPath("$.answers[1].outcome").value("BLANK"))
                .andExpect(jsonPath("$.answers[2].outcome").value("INCORRECT"))
                .andExpect(jsonPath("$.answers[2].selectedOption").value("F"));
        report(history + "/attempts/" + older).andExpect(status().isOk())
                .andExpect(jsonPath("$.attempt.score").value(80))
                .andExpect(jsonPath("$.attempt.earnedPoints").value(4))
                .andExpect(jsonPath("$.answers[0].outcome").value("UNKNOWN"));
        report(student + "/quizzes/" + withoutDue).andExpect(status().isOk())
                .andExpect(jsonPath("$.quiz.timing").value("NONE"))
                .andExpect(jsonPath("$.quiz.statistics.submissions").value(0))
                .andExpect(jsonPath("$.quiz.statistics.latestScore").isEmpty());
        report(student + "/quizzes/" + missingQuiz).andExpect(status().isOk())
                .andExpect(jsonPath("$.quiz.timing").value("OVERDUE"));
        report(other + "/quizzes/" + closedQuiz).andExpect(status().isOk())
                .andExpect(jsonPath("$.quiz.applicabilityKnown").value(false));
        report(other + "/progress?quizId=" + closedQuiz).andExpect(status().isOk())
                .andExpect(jsonPath("$.quizzes[?(@.id == '%s')].applicabilityKnown", closedQuiz).value(contains(false)));
        report("/classes/" + first + "/quizzes/" + gradedQuiz + "/results").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[?(@.student.enrollmentId == '%s')].quiz.statistics.latestScore",
                        otherEnrollment).value(contains(0)));
        report("/classes/" + first + "/quizzes/" + gradedQuiz + "/results?q=report-second").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].quiz.statistics.bestScore").value(0));
        mvc.perform(get("/api/instructor/classes/" + first + "/quizzes/" + gradedQuiz + "/results")
                .param("q", "đỗ ánh").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        report("/classes/" + first + "/quizzes/" + missingQuiz + "/results?q=report-second").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].quiz.statistics.submissions").value(0))
                .andExpect(jsonPath("$.items[0].quiz.timing").value("OVERDUE"));
        report("/classes/" + first + "/quizzes/" + gradedQuiz + "/results/questions").andExpect(status().isOk())
                .andExpect(jsonPath("$.latestSubmissions").value(2))
                .andExpect(jsonPath("$.questions[0].questionId").value("q3"))
                .andExpect(jsonPath("$.questions[0].incorrect").value(1))
                .andExpect(jsonPath("$.questions[0].comparable").value(1))
                .andExpect(jsonPath("$.questions[0].unknown").value(1))
                .andExpect(jsonPath("$.questions[?(@.questionId == 'q2')].blank", contains(1)));

        report(student + "/assignments/" + draft.getId()).andExpect(status().isNotFound());
        report(student + "/assignments/" + outsideAssignment.getId()).andExpect(status().isNotFound());
        report(other + "/assignments/" + selective.getId()).andExpect(status().isNotFound());
        report(student + "/quizzes/" + otherQuiz).andExpect(status().isNotFound());
        report(history + "/attempts/" + foreignAttempt).andExpect(status().isNotFound());
        report(student(first, secondEnrollment) + "/progress").andExpect(status().isNotFound());
        report(student(foreign, foreignEnrollment) + "/progress").andExpect(status().isNotFound());
        mvc.perform(get("/api/instructor" + student + "/progress")
                .session(login("report-first@algoventure.edu", "Learner@Test123"))).andExpect(status().isForbidden());
    }

    @Test
    void reportsEarnedPointsOnTheAssignedQuizScale() throws Exception {
        session = login(INSTRUCTOR, "Instructor@Test123");
        String owner = accounts.byEmail(INSTRUCTOR).id();
        String classId = classroom(owner, "Quiz points report");
        String fullEmail = "quiz-points-full@example.test";
        String zeroEmail = "quiz-points-zero@example.test";
        String full = createAccount(fullEmail, UserRole.LEARNER);
        String zero = createAccount(zeroEmail, UserRole.LEARNER);
        String fullEnrollment = enroll(classId, full);
        String zeroEnrollment = enroll(classId, zero);
        String pending = createAccount("quiz-points-pending@example.test", UserRole.LEARNER);
        String pendingEnrollment = enroll(classId, pending);
        String quizId = id();
        var question = Map.of("id", "q1", "prompt", "Select A", "correctOptionId", "a", "points", 5,
                "explanation", "", "options", List.of(Map.of("id", "a", "text", "A"), Map.of("id", "b", "text", "B")));
        em.persist(new Quiz(quizId, classId, "Five points", "", QuizStatus.PUBLISHED, null,
                json.writeValueAsString(List.of(question))));
        em.flush();
        for (var learner : Map.of(fullEmail, 0, zeroEmail, 1).entrySet()) {
            mvc.perform(post("/api/learner/assignments/" + quizId + "/attempts")
                    .header("Authorization", gameToken(learner.getKey()))
                    .contentType("application/json").content(json.writeValueAsString(Map.of(
                            "clientAttemptId", id(), "answers", List.of(Map.of("questionId", "q1", "selectedIndex", learner.getValue()))))))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.scorePercent").value(learner.getValue() == 0 ? 100 : 0))
                    .andExpect(jsonPath("$.earnedPoints").value(learner.getValue() == 0 ? 5 : 0))
                    .andExpect(jsonPath("$.maxPoints").value(5));
        }
        assertEquals("5/5", fixtures.scalar("""
                SELECT (result::jsonb ->> 'earnedPoints') || '/' || (result::jsonb ->> 'maxPoints')
                  FROM quiz_attempts WHERE user_id = ? AND quiz_id = ?
                """, String.class, full, quizId));
        String results = "/classes/" + classId + "/quizzes/" + quizId + "/results";
        report(results).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.student.enrollmentId == '%s')].quiz.statistics.bestPoints",
                        fullEnrollment).value(contains(5)))
                .andExpect(jsonPath("$.items[?(@.student.enrollmentId == '%s')].quiz.statistics.bestPoints",
                        zeroEnrollment).value(contains(0)))
                .andExpect(jsonPath("$.items[?(@.student.enrollmentId == '%s')].quiz.statistics.submissions",
                        pendingEnrollment).value(contains(0)))
                .andExpect(jsonPath("$.items[0].quiz.maxPoints").value(5));
        report(student(classId, fullEnrollment) + "/progress").andExpect(status().isOk())
                .andExpect(jsonPath("$.score").value(100))
                .andExpect(jsonPath("$.quizzes[0].statistics.bestPoints").value(5));
        em.persist(new QuizAttempt(id(), pending, quizId, id(), FIRST, "{}", 60));
        em.flush();
        report(student(classId, pendingEnrollment) + "/quizzes/" + quizId).andExpect(status().isOk())
                .andExpect(jsonPath("$.quiz.statistics.bestPoints").isEmpty())
                .andExpect(jsonPath("$.attempts.items[0].earnedPoints").isEmpty());

        String weightedId = id();
        var questions = new ArrayList<Map<String, Object>>();
        var correct = new ArrayList<Map<String, Object>>();
        for (int index = 0; index < 11; index++) {
            String questionId = "weighted-" + index;
            var weighted = new LinkedHashMap<String, Object>(question);
            weighted.put("id", questionId);
            weighted.put("points", index == 10 ? 1 : 20);
            questions.add(weighted);
            correct.add(Map.of("questionId", questionId, "selectedIndex", 0));
        }
        em.persist(new Quiz(weightedId, classId, "Weighted points", "", QuizStatus.PUBLISHED, null,
                json.writeValueAsString(questions)));
        em.persist(new QuizAttempt(id(), full, weightedId, id(), FIRST,
                json.writeValueAsString(Map.of("answers", correct, "total", 11, "correctCount", 11)), 100));
        var almost = new ArrayList<>(correct);
        almost.set(10, Map.of("questionId", "weighted-10", "selectedIndex", 1));
        em.persist(new QuizAttempt(id(), full, weightedId, id(), LATEST,
                json.writeValueAsString(Map.of("answers", almost, "total", 11, "correctCount", 10)), 100));
        em.persist(new QuizAttempt(id(), zero, weightedId, id(), FIRST, "{}", 100));
        em.flush();
        report(student(classId, fullEnrollment) + "/quizzes/" + weightedId).andExpect(status().isOk())
                .andExpect(jsonPath("$.quiz.maxPoints").value(201))
                .andExpect(jsonPath("$.quiz.statistics.bestPoints").value(201))
                .andExpect(jsonPath("$.attempts.items[0].earnedPoints").value(200))
                .andExpect(jsonPath("$.attempts.items[0].score").value(100));
        String ambiguous = student(classId, zeroEnrollment) + "/quizzes/" + weightedId;
        report(ambiguous).andExpect(status().isOk())
                .andExpect(jsonPath("$.quiz.statistics.bestPoints").isEmpty())
                .andExpect(jsonPath("$.attempts.items[0].earnedPoints").isEmpty());
        em.persist(new QuizAttempt(id(), zero, weightedId, id(), LATEST, "{\"earnedPoints\":201,\"maxPoints\":201}", 100));
        em.flush();
        report(ambiguous).andExpect(status().isOk())
                .andExpect(jsonPath("$.quiz.statistics.bestPoints").value(201))
                .andExpect(jsonPath("$.attempts.items[0].earnedPoints").value(201));
    }

    @Test
    void distinguishesUnstartedRejectedInsertionAndServerGradedZeroInAssignmentReports() throws Exception {
        session = login(INSTRUCTOR, "Instructor@Test123");
        String owner = accounts.byEmail(INSTRUCTOR).id();
        String email = "report-practice-status@example.test";
        String learner = createAccount(email, UserRole.LEARNER);
        String classId = classroom(owner, "Practice outcomes");
        String enrollment = enroll(classId, learner);
        String assignmentId = assignment(classId, owner, "Practice outcomes", AssignmentStatus.ACTIVE, learner,
                LocalDate.now().plusDays(2), "[\"selection\",\"insertion\",\"bubble\",\"merge\",\"quick\",\"binary\",\"linear\"]").getId();
        String token = gameToken(email);
        var issued = json.readTree(mvc.perform(post("/api/game/me/sort-challenges").header("Authorization", token)
                        .param("lessonId", "insertion").param("assignmentId", assignmentId))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String insertionAttempt = issued.path("clientAttemptId").asText();
        Instant now = Instant.now();
        var started = event(1, "started");
        started.put("occurredAt", now);
        started.put("elapsedMs", 0);
        var ended = event(2, "completed");
        ended.put("occurredAt", now.plusMillis(100));
        ended.put("elapsedMs", 100);
        ended.put("clientTimeScore", 0);
        var upload = Map.ofEntries(Map.entry("schemaVersion", 1), Map.entry("engineVersion", "gameplay-v1"),
                Map.entry("source", "classroom"), Map.entry("lessonId", "insertion"), Map.entry("mode", "play"),
                Map.entry("difficulty", "hard"), Map.entry("stage", 1), Map.entry("startedAt", now),
                Map.entry("assignmentId", assignmentId), Map.entry("serverChallengeId", insertionAttempt),
                Map.entry("events", List.of(started, ended)));
        mvc.perform(put("/api/game/me/learning-attempts/" + insertionAttempt).param("format", "gameplay-v1")
                .header("Authorization", token).contentType("application/json").content(json.writeValueAsString(upload)))
                .andExpect(status().isOk());
        mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
                .content(json.writeValueAsString(Map.of("clientAttemptId", insertionAttempt, "assignmentId", assignmentId,
                        "lessonId", "insertion", "stage", 1, "actions", List.of()))))
                .andExpect(status().isBadRequest());

        String zero = id();
        em.persist(new GameChallenge(zero, learner, "bubble", assignmentId, "hard", "{}", 30));
        em.persist(new GameChallenge(id(), learner, "binary", assignmentId, "hard", "{}", 30));
        var graded = new LearningAttempt(learner, zero, "bubble",
                json.writeValueAsString(Map.of("assignmentId", assignmentId, "source", "classroom")), now);
        graded.acknowledge(AttemptStatus.COMPLETED, 1, null);
        em.persist(graded);
        String linearMetadata = json.writeValueAsString(Map.of("assignmentId", assignmentId, "source", "classroom"));
        var previousGrade = new LearningAttempt(learner, id(), "linear", linearMetadata, now.minusSeconds(20));
        previousGrade.acknowledge(AttemptStatus.COMPLETED, 1, null);
        previousGrade.finalizeLegacyScore("{\"score\":0}");
        em.persist(previousGrade);
        var retry = new LearningAttempt(learner, id(), "linear", linearMetadata, now);
        retry.acknowledge(AttemptStatus.ABANDONED, 1, null);
        em.persist(retry);
        for (var sample : Map.of("merge", AttemptStatus.TIMED_OUT, "quick", AttemptStatus.ABANDONED).entrySet()) {
            var pending = new LearningAttempt(learner, id(), sample.getKey(),
                    json.writeValueAsString(Map.of("assignmentId", assignmentId, "source", "classroom")), now);
            pending.acknowledge(sample.getValue(), 1, null);
            em.persist(pending);
        }
        fixtures.update("""
                INSERT INTO game_stage_scores(user_id, client_attempt_id, lesson_id, stage, time_score, stars,
                    valid_moves, verified_errors, terminal, ranked, earned_at)
                VALUES (?, ?, 'bubble', 1, 0, 1, 1, 4, true, false, ?)
                """, learner, zero, OffsetDateTime.now(ZoneOffset.UTC));
        fixtures.update("""
                UPDATE learning_attempts SET received_at = ?, updated_at = ? WHERE user_id = ? AND client_attempt_id = ?
                """, now.minusSeconds(20).atOffset(ZoneOffset.UTC), now.minusSeconds(10).atOffset(ZoneOffset.UTC),
                learner, previousGrade.getClientAttemptId());

        String base = student(classId, enrollment);
        String details = base + "/assignments/" + assignmentId;
        for (String endpoint : List.of(details, base + "/progress")) {
            String items = endpoint.equals(details) ? "$.items" : "$.assignmentItems['" + assignmentId + "']";
            report(endpoint).andExpect(status().isOk())
                    .andExpect(jsonPath(items + "[0].status").value("NOT_STARTED"))
                    .andExpect(jsonPath(items + "[0].score").isEmpty())
                    .andExpect(jsonPath(items + "[0].latestAttemptAt").isEmpty())
                    .andExpect(jsonPath(items + "[1].lessonId").value("insertion"))
                    .andExpect(jsonPath(items + "[1].status").value("ATTEMPTED"))
                    .andExpect(jsonPath(items + "[1].score").isEmpty())
                    .andExpect(jsonPath(items + "[1].latestAttemptAt").isNotEmpty())
                    .andExpect(jsonPath(items + "[1].hasAttemptHistory").value(true))
                    .andExpect(jsonPath(items + "[2].status").value("GRADED"))
                    .andExpect(jsonPath(items + "[2].score").value(0))
                    .andExpect(jsonPath(items + "[2].completedAt").isEmpty())
                    .andExpect(jsonPath(items + "[3].status").value("TIMED_OUT"))
                    .andExpect(jsonPath(items + "[4].status").value("ABANDONED"))
                    .andExpect(jsonPath(items + "[5].status").value("STARTED"))
                    .andExpect(jsonPath(items + "[6].status").value("GRADED"))
                    .andExpect(jsonPath(items + "[6].score").value(0));
        }
        report(details + "/lessons/insertion/attempts").andExpect(status().isOk())
                .andExpect(jsonPath("$.attempts.items[0].id").value(insertionAttempt));
    }

    @Test
    void drillsFromAssignedLessonsIntoPaginatedServerVerifiedPracticeActions() throws Exception {
        session = login(INSTRUCTOR, "Instructor@Test123");
        String owner = accounts.byEmail(INSTRUCTOR).id();
        String learnerEmail = "practice-history@algoventure.edu";
        String learner = createAccount(learnerEmail, UserRole.LEARNER);
        String otherLearner = createAccount("practice-history-other@algoventure.edu", UserRole.LEARNER);
        String classId = classroom(owner, "Practice history");
        String otherClass = classroom(owner, "Other practice history");
        String enrollment = enroll(classId, learner);
        String otherEnrollment = enroll(classId, otherLearner);
        String enrollmentInOtherClass = enroll(otherClass, learner);
        String assignmentId = assignment(classId, owner, "Search and sort", AssignmentStatus.ACTIVE, learner, null,
                "[\"linear\",\"binary\",\"bubble\",\"selection\"]").getId();
        String outsideAssignment = assignment(otherClass, owner, "Other search", AssignmentStatus.ACTIVE, learner, null,
                "[\"linear\"]").getId();
        em.persist(CompletionRecord.assignment(id(), assignmentId, learner, "selection", FIRST.toInstant()));
        String token = gameToken(learnerEmail);
        var linearEvents = new ArrayList<Map<String, Object>>();
        linearEvents.add(event(1, "started"));
        for (int i = 2; i <= 31; i++) linearEvents.add(action(i, "scan", 2, "accepted"));
        linearEvents.add(action(32, "scan", 0, "rejected"));
        linearEvents.add(action(33, "hint", 0, "accepted"));
        linearEvents.add(event(34, "abandoned"));
        String linear = uploadSearch(token, assignmentId, "classroom", "linear", linearEvents);
        String free = uploadSearch(token, null, "map", "linear", List.of(action(1, "scan", 0, "accepted")));
        String outside = uploadSearch(token, outsideAssignment, "classroom", "linear", List.of(action(1, "scan", 0, "accepted")));
        String binary = uploadSearch(token, assignmentId, "classroom", "binary", List.of(
                action(1, "choose-middle", 1, "accepted"), action(2, "move-left", 2, "accepted"),
                action(3, "choose-middle", 2, "accepted"), event(4, "completed")));
        String bubble = uploadBubble(token, assignmentId);

        String legacy = id();
        for (int i = 0; i < 10; i++) {
            var metadata = Map.of("assignmentId", assignmentId, "source", "classroom",
                    "activity", i == 0 ? "supplementary" : "minigame", "engineVersion", "gameplay-v1");
            em.persist(new LearningAttempt(learner, i == 0 ? legacy : id(), "linear",
                    json.writeValueAsString(metadata), FIRST.toInstant()));
        }
        fixtures.update("""
                update learning_attempts set received_at = case when client_attempt_id = ? then cast(? as timestamptz)
                    else cast(? as timestamptz) end where user_id = ? and lesson_id = 'linear'
                """, linear, LATEST, FIRST, learner);
        em.find(Assignment.class, assignmentId).archive(LATEST);

        String base = student(classId, enrollment) + "/assignments/" + assignmentId;
        String history = base + "/lessons/";
        String linearHistory = history + "linear/attempts";
        report(base).andExpect(status().isOk())
                .andExpect(jsonPath("$.practiceEvidence[?(@.lessonId == 'linear')].minigameAttempts").value(contains(10)));
        report(linearHistory).andExpect(status().isOk())
                .andExpect(jsonPath("$.context.lessonId").value("linear"))
                .andExpect(jsonPath("$.summary.minigameAttempts").value(10))
                .andExpect(jsonPath("$.summary.supplementaryAttempts").value(1))
                .andExpect(jsonPath("$.attempts.total").value(11))
                .andExpect(jsonPath("$.attempts.pages").value(2))
                .andExpect(jsonPath("$.attempts.items[0].id").value(linear))
                .andExpect(jsonPath("$.attempts.items[0].status").value("abandoned"))
                .andExpect(jsonPath("$.attempts.items[0].actions").doesNotExist());
        report(linearHistory + "?page=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.attempts.items.length()").value(1))
                .andExpect(jsonPath("$.attempts.total").value(11));
        report(linearHistory + "/" + linear).andExpect(status().isOk())
                .andExpect(jsonPath("$.actions.total").value(32))
                .andExpect(jsonPath("$.actions.items[0].sequence").value(2))
                .andExpect(jsonPath("$.actions.items[0].verification").value("INCORRECT"))
                .andExpect(jsonPath("$.actions.items[0].elapsedMs").value(2000))
                .andExpect(jsonPath("$.actions.items[0].rawEvent").doesNotExist());
        report(linearHistory + "/" + linear + "?page=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.actions.items[0].sequence").value(32))
                .andExpect(jsonPath("$.actions.items[0].verification").value("CORRECT"))
                .andExpect(jsonPath("$.actions.items[1].action").value("hint"))
                .andExpect(jsonPath("$.actions.items[1].verification").value("UNVERIFIED"));
        report(linearHistory + "/" + legacy).andExpect(status().isOk())
                .andExpect(jsonPath("$.attempt.supplementary").value(true))
                .andExpect(jsonPath("$.actions.total").value(0));
        report(history + "selection/attempts").andExpect(status().isOk())
                .andExpect(jsonPath("$.completedAt").value(FIRST.toInstant().toString()))
                .andExpect(jsonPath("$.attempts.total").value(0));
        report(history + "binary/attempts/" + binary).andExpect(status().isOk())
                .andExpect(jsonPath("$.attempt.status").value("completed"))
                .andExpect(jsonPath("$.actions.items[1].action").value("move-left"))
                .andExpect(jsonPath("$.actions.items[1].index").value(2));
        report(history + "bubble/attempts/" + bubble).andExpect(status().isOk())
                .andExpect(jsonPath("$.actions.items[0].action").value("swap"))
                .andExpect(jsonPath("$.actions.items[0].index").value(0))
                .andExpect(jsonPath("$.actions.items[0].target").value(1))
                .andExpect(jsonPath("$.actions.items[0].verification").value("CORRECT"));

        report(linearHistory + "/" + free).andExpect(status().isNotFound());
        report(linearHistory + "/" + outside).andExpect(status().isNotFound());
        report(linearHistory + "/" + binary).andExpect(status().isNotFound());
        report(history + "insertion/attempts").andExpect(status().isNotFound());
        report(student(classId, otherEnrollment) + "/assignments/" + assignmentId + "/lessons/linear/attempts")
                .andExpect(status().isNotFound());
        report(student(otherClass, enrollmentInOtherClass) + "/assignments/" + assignmentId + "/lessons/linear/attempts/" + linear)
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/instructor" + linearHistory)
                .session(login(learnerEmail, "Learner@Test123"))).andExpect(status().isForbidden());
    }

    private String gameToken(String email) throws Exception {
        var response = mvc.perform(post("/api/game/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("email", email, "password", "Learner@Test123"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsString()).path("token").asText();
    }

    private String uploadSearch(String token, String assignmentId, String source, String lesson,
            List<Map<String, Object>> events) throws Exception {
        var body = new LinkedHashMap<String, Object>(Map.of("schemaVersion", 1, "engineVersion", "gameplay-v1",
                "source", source, "lessonId", lesson, "mode", "play", "difficulty", "easy",
                "stage", 1, "startedAt", FIRST.toInstant(), "inputSnapshot", Map.of("values", List.of(1, 3, 5), "target", 5),
                "events", events));
        if (assignmentId != null) body.put("assignmentId", assignmentId);
        return upload(token, body, "gameplay-v1");
    }

    private String uploadBubble(String token, String assignmentId) throws Exception {
        var swap = event(1, "move");
        swap.putAll(Map.of("itemId", 0, "targetIndex", 1, "inputMethod", "mouse", "before", Map.of(
                "items", List.of(Map.of("id", 0, "value", 2), Map.of("id", 1, "value", 1)), "pair", 0, "end", 1, "pass", 1)));
        return upload(token, Map.of("schemaVersion", 1, "engineVersion", "bubble-v1", "source", "classroom",
                "lessonId", "bubble", "mode", "play", "difficulty", "easy", "assignmentId", assignmentId,
                "startedAt", FIRST.toInstant(), "input", List.of(2, 1), "events", List.of(swap, event(2, "completed"))), null);
    }

    private String upload(String token, Map<String, Object> body, String format) throws Exception {
        String attempt = id();
        var request = put("/api/game/me/learning-attempts/" + attempt).header("Authorization", token)
                .contentType("application/json").content(json.writeValueAsString(body));
        if (format != null) request.param("format", format);
        mvc.perform(request).andExpect(status().isOk());
        return attempt;
    }

    private static Map<String, Object> event(int sequence, String kind) {
        return new LinkedHashMap<>(Map.of("eventId", id(), "sequence", sequence, "kind", kind,
                "elapsedMs", sequence * 1000, "occurredAt", FIRST.plusSeconds(sequence).toInstant()));
    }

    private static Map<String, Object> action(int sequence, String code, int index, String clientOutcome) {
        var event = event(sequence, "action");
        event.putAll(Map.of("action", code, "index", index, "clientOutcome", clientOutcome));
        return event;
    }

    private ResultActions report(String path) throws Exception {
        return mvc.perform(get("/api/instructor" + path).session(session));
    }

    private MockHttpSession login(String email, String password) throws Exception {
        return (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
                .content("""
                        {"email":"%s","password":"%s"}
                        """.formatted(email, password))).andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }

    private String createAccount(String email, UserRole role) {
        String id = id();
        accounts.create(id, email, "Đỗ Ánh", passwords.encode("Learner@Test123"), role, UserStatus.ACTIVE);
        return id;
    }

    private String classroom(String owner, String name) {
        String id = id();
        em.persist(new Classroom(id, owner, name, name.toLowerCase(java.util.Locale.ROOT), "", ClassroomLevel.BASIC));
        return id;
    }

    private String enroll(String classId, String userId) {
        String id = id();
        em.persist(new Enrollment(id, classId, userId));
        return id;
    }

    private Assignment assignment(String classId, String owner, String title, AssignmentStatus status, String userId) {
        return assignment(classId, owner, title, status, userId, PAST_DUE, "[\"bubble\",\"selection\"]");
    }

    private Assignment assignment(String classId, String owner, String title, AssignmentStatus status, String userId,
            LocalDate due, String lessons) {
        var template = new AssignmentTemplate(id(), owner, title, "", lessons, "{}");
        em.persist(template);
        if (status != AssignmentStatus.DRAFT) template.lock(OffsetDateTime.now(ZoneOffset.UTC));
        var assignment = new Assignment(id(), classId, template, status, due, List.of(userId), null);
        em.persist(assignment);
        return assignment;
    }

    private String quiz(String classId, String title, QuizStatus status, LocalDate due) {
        String id = id();
        em.persist(new Quiz(id, classId, title, "", status, due, QUESTIONS));
        return id;
    }

    private String practice(String userId, String assignmentId, String source, String activity) {
        String attempt = id();
        em.persist(new LearningAttempt(userId, attempt, "bubble", """
                {"source":"%s","assignmentId":"%s","activity":"%s","engineVersion":"bubble-v1"}
                """.formatted(source, assignmentId, activity), FIRST.toInstant()));
        return attempt;
    }

    private void move(String userId, String attempt, int sequence, boolean first, boolean correct) {
        em.persist(new LearningInteraction(userId, attempt, sequence, id(), "move", FIRST.toInstant(), "{}", """
                {"firstResponse":%s,"correct":%s}
                """.formatted(first, correct), FIRST.toInstant()));
    }

    private static String student(String classId, String enrollmentId) {
        return "/classes/" + classId + "/students/" + enrollmentId;
    }

    private static String id() {
        return UUID.randomUUID().toString();
    }
}
