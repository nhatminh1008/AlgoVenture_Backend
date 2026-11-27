package edu.algoventure.service;

import edu.algoventure.dto.response.QuizRecipientOption;
import edu.algoventure.dto.response.QuizResponse;
import java.util.List;

import edu.algoventure.dto.request.SaveQuizRequest;

public interface QuizService {
    QuizResponse save(String owner, String quizId, SaveQuizRequest request);

    List<QuizRecipientOption> recipientOptions(String owner, String classId, String quizId);

    QuizResponse addRecipients(String owner, String classId, String quizId, List<String> recipientUserIds);

    void remove(String owner, String quizId);

    void close(String owner, String quizId);
}
