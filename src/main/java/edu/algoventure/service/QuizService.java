package edu.algoventure.service;

import edu.algoventure.dto.response.QuizRecipientOption;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.dto.response.QuizTemplateResponse;
import edu.algoventure.dto.request.DeliverQuizTemplateRequest;
import edu.algoventure.dto.request.SaveQuizTemplateRequest;
import java.util.List;

import edu.algoventure.dto.request.SaveQuizRequest;

public interface QuizService {
    QuizResponse save(String owner, String quizId, SaveQuizRequest request);

    List<QuizTemplateResponse> templates(String owner);
    QuizTemplateResponse saveTemplate(String owner, String id, SaveQuizTemplateRequest request);
    QuizTemplateResponse duplicateTemplate(String owner, String id);
    QuizTemplateResponse copyToLibrary(String owner, String classId, String quizId);
    void archiveTemplate(String owner, String id);
    QuizResponse deliverTemplate(String owner, String classId, DeliverQuizTemplateRequest request);

    List<QuizRecipientOption> recipientOptions(String owner, String classId, String quizId);

    QuizResponse addRecipients(String owner, String classId, String quizId, List<String> recipientUserIds);

    void remove(String owner, String quizId);

    void close(String owner, String quizId);

    QuizResponse publishAnswers(String owner, String quizId, boolean published);
}
