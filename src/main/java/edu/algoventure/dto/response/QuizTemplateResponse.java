package edu.algoventure.dto.response;

import edu.algoventure.dto.request.QuizQuestionRequest;
import java.util.List;

public record QuizTemplateResponse(
        String id, String title, String description, boolean locked, List<QuizQuestionRequest> questions) {}
