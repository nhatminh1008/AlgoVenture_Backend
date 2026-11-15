package edu.algoventure.dto.response;

import java.util.List;

import lombok.Value;

@Value
public class InstructorStateResponse {
    List<ClassroomResponse> classes;
    List<AssignmentResponse> assignments;
    List<QuizResponse> quizzes;
    List<StudentProgressResponse> students;
}
