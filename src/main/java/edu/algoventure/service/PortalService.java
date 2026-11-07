package edu.algoventure.service;

import edu.algoventure.model.Catalog;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import static edu.algoventure.dto.PortalDtos.*;

public interface PortalService {
    Catalog catalog();
    String id();
    String encode(Object value);
    Object decode(String value);
    Map<String, Object> map(Object... pairs);
    void audit(String actor, String action);
    Map<String, Object> classroom(ResultSet r) throws SQLException;
    Map<String, Object> ownedClass(String classId, String owner);
    Map<String, Object> assignment(ResultSet r) throws SQLException;
    Map<String, Object> quiz(ResultSet r) throws SQLException;
    Map<String, Object> state(String owner);
    Map<String, Object> student(String enrollmentId, String uid, String cid, String name, String email);
    Map<String, Object> saveClass(String owner, String classId, Classroom v);
    Map<String, Object> learnerAssignment(String uid, String id, String lesson);
    Map<String, Object> saveAssignment(String owner, String assignmentId, Assignment v);
    void validateQuiz(Quiz v);
    Map<String, Object> saveQuiz(String owner, String quizId, Quiz v);
    void removeQuiz(String owner, String quizId);
}
