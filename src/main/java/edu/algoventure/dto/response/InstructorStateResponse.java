package edu.algoventure.dto.response;

import java.util.List;
import java.util.Map;

import lombok.Value;
import lombok.With;

@Value
public class InstructorStateResponse {
    List<ClassroomResponse> classes;
    List<AssignmentResponse> assignments;
    List<QuizResponse> quizzes;
    List<StudentProgressResponse> students;
    @With Map<String, String> sortPolicies;

    public InstructorStateResponse(List<ClassroomResponse> classes, List<AssignmentResponse> assignments,
        List<QuizResponse> quizzes, List<StudentProgressResponse> students) {
        this(classes, assignments, quizzes, students, Map.of());
    }

    public InstructorStateResponse(List<ClassroomResponse> classes, List<AssignmentResponse> assignments,
        List<QuizResponse> quizzes, List<StudentProgressResponse> students, Map<String, String> sortPolicies) {
        this.classes = classes;
        this.assignments = assignments;
        this.quizzes = quizzes;
        this.students = students;
        this.sortPolicies = sortPolicies;
    }
}
