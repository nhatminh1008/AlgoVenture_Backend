package edu.algoventure.service;

import com.fasterxml.jackson.core.type.TypeReference;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.dto.response.StudentProgressResponse;
import edu.algoventure.dto.response.InstructorStateResponse;
import edu.algoventure.dto.response.StudentResultsResponse;

import java.util.List;
import java.util.Map;

import edu.algoventure.model.Assignment;
import edu.algoventure.model.Classroom;
import edu.algoventure.model.Quiz;


public interface PortalService {
    CatalogService catalog();

    String id();

    String encode(Object value);

    Object decode(String value);

    <T> T decode(String value, TypeReference<T> type);

    <T> T decode(String value, Class<T> type);

    Map<String, Object> map(Object... pairs);

    ClassroomResponse classroom(Classroom classroom);

    ClassroomResponse ownedClass(String classId, String owner);

    Classroom activeClassForWrite(String classId);

    Classroom activeOwnedClassForWrite(String classId, String owner);

    Classroom ownedClassForWrite(String classId, String owner);
    Classroom lockOwnedClassForDelivery(String classId, String owner);

    Classroom ownedAssignmentClassForWrite(String assignmentId, String owner);

    Classroom ownedQuizClassForWrite(String quizId, String owner);

    AssignmentResponse assignment(Assignment assignment);

    QuizResponse quiz(Quiz quiz);

    List<QuizResponse> quizResponses(List<Quiz> quizzes);

    InstructorStateResponse state(String owner);

    StudentResultsResponse studentResults(String owner, String classId);

    StudentProgressResponse student(String enrollmentId, String uid, String cid, String name, String email);

    AssignmentResponse learnerAssignment(String uid, String id, String lesson);

    AssignmentResponse learnerAssignment(String uid, String id, String lesson, boolean requireOpen);

    AssignmentResponse learnerAssignmentForAttempt(String uid, String id, String lesson, int stage);

    void requireAssignmentAttemptUncompleted(AssignmentResponse assignment, String uid, String lesson, int stage);
}
