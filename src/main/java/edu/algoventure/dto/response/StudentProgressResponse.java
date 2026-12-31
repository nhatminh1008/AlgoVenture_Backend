package edu.algoventure.dto.response;

import java.time.LocalDate;
import java.time.Instant;
import lombok.Value;

@Value
public class StudentProgressResponse {
  String id;
  String classId;
  String name;
  String email;
  Double score;
  int quizzesSubmitted;
  int completedLessons;
  int assignedLessons;
  Long progressPercent;
  String userId;
  int overdueAssignments;
  int overdueQuizzes;
  LocalDate nextDue;
  int overduePracticeItems;
  boolean unavailable;
  Instant nextQuizDueAt;
  boolean nextQuizPreciseDeadline;
  Instant nextGameDueAt;
  boolean nextGamePreciseDeadline;
}
