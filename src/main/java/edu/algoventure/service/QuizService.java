package edu.algoventure.service;

import edu.algoventure.dto.response.QuizResponse;

import edu.algoventure.dto.request.SaveQuizRequest;

public interface QuizService {
    void validate(SaveQuizRequest request);

    QuizResponse save(String owner, String quizId, SaveQuizRequest request);

    void remove(String owner, String quizId);

    void close(String owner, String quizId);

    void archive(String owner, String quizId);
}
