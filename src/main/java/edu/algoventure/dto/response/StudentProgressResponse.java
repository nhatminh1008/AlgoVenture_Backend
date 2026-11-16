package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class StudentProgressResponse {
  String id;
  String classId;
  String name;
  String email;
  Long score;
  int quizzesSubmitted;
  int completedLessons;
  int assignedLessons;
  Long progressPercent;
  String userId;
  int overdueAssignments;
  int overdueQuizzes;
}
