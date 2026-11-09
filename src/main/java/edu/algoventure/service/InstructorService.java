package edu.algoventure.service;

import java.io.IOException;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.multipart.MultipartFile;
import static edu.algoventure.dto.PortalDtos.*;
import static edu.algoventure.dto.AdminDtos.PersonalProfile;

public interface InstructorService {
    String owner(Authentication authentication);
    Object updateMyProfile(Authentication authentication, PersonalProfile profile);
    Map<String, Object> state(Authentication authentication);
    Object curriculum();
    Object practice(Authentication authentication, String classId);
    Object createClass(Authentication authentication, Classroom classroom);
    Object updateClass(Authentication authentication, String classId, Classroom classroom);
    Object createAssignment(Authentication authentication, Assignment assignment);
    Object updateAssignment(Authentication authentication, String assignmentId, Assignment assignment);
    Object createQuiz(Authentication authentication, Quiz quiz);
    Object updateQuiz(Authentication authentication, String quizId, Quiz quiz);
    void deleteQuiz(Authentication authentication, String quizId);
    Object materials(Authentication authentication, String classId);
    Object upload(Authentication authentication, String classId, MultipartFile file, String title, String description) throws IOException;
    ResponseEntity<byte[]> download(Authentication authentication, String classId, String materialId);
    void deleteMaterial(Authentication authentication, String classId, String materialId);
}
