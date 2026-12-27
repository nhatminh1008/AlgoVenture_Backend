package edu.algoventure.service;

import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.InstructorStateResponse;
import edu.algoventure.dto.response.StudentResultsResponse;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.response.PracticeReportResponse;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.dto.response.QuizRecipientOption;

import java.util.List;

import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.dto.request.SaveQuizRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;

import org.springframework.security.core.Authentication;

public interface InstructorService {
    String owner(Authentication authentication);

    AccountResponse updateMyProfile(Authentication authentication, UpdatePersonalProfileRequest profile);

    InstructorStateResponse state(Authentication authentication);

    StudentResultsResponse studentResults(Authentication authentication, String classId);

    JsonNode curriculum();

    PracticeReportResponse practice(Authentication authentication, String classId);

    ClassroomResponse createClass(Authentication authentication, SaveClassroomRequest classroom);

    ClassroomResponse updateClass(Authentication authentication, String classId, SaveClassroomRequest classroom);

    void archiveClass(Authentication authentication, String classId);

    AssignmentResponse createAssignment(Authentication authentication, SaveAssignmentRequest assignment);

    AssignmentResponse updateAssignment(Authentication authentication, String assignmentId, SaveAssignmentRequest assignment);

    void closeAssignment(Authentication authentication, String assignmentId);

    void archiveAssignment(Authentication authentication, String assignmentId);

    QuizResponse createQuiz(Authentication authentication, SaveQuizRequest quiz);

    QuizResponse updateQuiz(Authentication authentication, String quizId, SaveQuizRequest quiz);

    List<QuizRecipientOption> quizRecipientOptions(Authentication authentication, String classId, String quizId);
    QuizResponse addQuizRecipients(Authentication authentication, String classId, String quizId, List<String> recipientUserIds);
    void deleteQuiz(Authentication authentication, String quizId);
}
