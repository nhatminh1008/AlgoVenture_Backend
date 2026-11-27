package edu.algoventure.service.impl;

import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.model.Assignment;
import edu.algoventure.model.AssignmentTemplate;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static edu.algoventure.dto.response.InstructorProgressResponse.*;
import static edu.algoventure.service.impl.InstructorProgressRules.*;
import static org.junit.jupiter.api.Assertions.*;

class InstructorProgressRulesTest {
    @Test
    void timingUsesInclusiveCutoffAnd72HoursInClassroomTime() {
        var due = LocalDate.of(2026, 11, 16);
        var cutoff = Instant.parse("2026-11-16T17:00:00Z");
        var assignment = new Assignment("set", "class",
                new AssignmentTemplate("template", "instructor", "Set", "", "[]", "{}"),
                AssignmentStatus.ACTIVE, due, List.of("student"), null);
        assertEquals(cutoff, ClassroomDeadline.cutoff(due));
        assertFalse(ClassroomDeadline.expired(due, cutoff.minusNanos(1)));
        assertTrue(ClassroomDeadline.expired(due, cutoff));
        assertEquals(Timing.NONE, at(assignment, cutoff.minus(Duration.ofHours(72)).minusNanos(1)));
        assertEquals(Timing.DUE_SOON, at(assignment, cutoff.minus(Duration.ofHours(72))));
        assertEquals(Timing.DUE_SOON, at(assignment, cutoff.minusNanos(1)));
        assertEquals(Timing.OVERDUE, at(assignment, cutoff));
        assertEquals(Timing.NONE, timing(false, Reception.EXPIRED, cutoff, cutoff));
        assignment.close();
        assertEquals(Timing.NONE, at(assignment, cutoff));
    }

    @Test
    void explicitDeadlineClosesAtTheSelectedHourAndMinute() {
        var due = LocalDate.of(2026, 11, 16);
        var time = LocalTime.of(18, 30);
        var cutoff = Instant.parse("2026-11-16T11:30:00Z");
        var assignment = new Assignment("set", "class",
                new AssignmentTemplate("template", "instructor", "Set", "", "[]", "{}"),
                AssignmentStatus.ACTIVE, due, List.of("student"), null);
        assignment.configureAttempts(time, 2, false);
        assertEquals(cutoff, ClassroomDeadline.cutoff(due, time));
        assertEquals(Timing.DUE_SOON, at(assignment, cutoff.minusNanos(1)));
        assertEquals(Timing.OVERDUE, at(assignment, cutoff));
        assertEquals(Instant.parse("2026-11-15T17:00:00Z"), ClassroomDeadline.cutoff(due, LocalTime.MIDNIGHT));
    }

    private Timing at(Assignment assignment, Instant now) {
        return timing(true, reception(assignment, false, now),
                ClassroomDeadline.cutoff(assignment.getDue(), assignment.getDueTime()), now);
    }
}
