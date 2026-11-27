package edu.algoventure.service;

import edu.algoventure.dto.response.LearnerClassResponse;
import edu.algoventure.dto.response.LearnerAssignmentResponse;
import edu.algoventure.dto.response.QuizSubmissionResponse;

import java.util.List;

import edu.algoventure.dto.request.JoinClassRequest;
import edu.algoventure.dto.request.SubmitQuizRequest;

import java.util.Map;

import org.springframework.security.core.Authentication;


public interface LearnerService {
    String user(Authentication a);

    void enrolled(String uid, String cid);

    LearnerClassResponse classroom(String uid, String cid);

    List<LearnerClassResponse> classes(Authentication a);

    LearnerClassResponse join(Authentication a, JoinClassRequest v);

    void leave(Authentication a, String cid);

    String deadline(Object date, java.time.LocalTime time);


    List<LearnerAssignmentResponse> assignments(Authentication a, String cid);

    LearnerAssignmentResponse assignment(Authentication a, String id);

    QuizSubmissionResponse submit(Authentication a, String id, SubmitQuizRequest v);

    List<QuizSubmissionResponse> attempts(Authentication a, String id);
}
