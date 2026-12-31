package edu.algoventure.service;

import edu.algoventure.dto.request.QuizAnswerRequest;
import edu.algoventure.dto.response.*;
import edu.algoventure.exception.ApplicationException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** All grading uses the original question and option IDs, regardless of the presented order. */
final class QuizPaper {
    private QuizPaper() {}

    static List<LearnerQuestionResponse> shuffled(List<QuizQuestionResponse> questions) {
        var result = new ArrayList<LearnerQuestionResponse>();
        for (var question : questions) {
            var options = new ArrayList<>(question.getOptions());
            Collections.shuffle(options);
            result.add(LearnerQuestionResponse.present(question, options, false));
        }
        Collections.shuffle(result);
        return result;
    }

    static List<LearnerQuestionResponse> review(List<QuizQuestionResponse> questions,
                                                 List<LearnerQuestionResponse> presentation) {
        if (presentation.isEmpty())
            return questions.stream().map(q -> LearnerQuestionResponse.present(q, q.getOptions(), true)).toList();
        var originals = new HashMap<String, QuizQuestionResponse>();
        for (var question : questions) originals.put(question.getId(), question);
        return presentation.stream().map(shown -> {
            var question = originals.get(shown.getId());
            var options = new HashMap<String, QuizOptionResponse>();
            for (var option : question.getOptions()) options.put(option.getId(), option);
            return LearnerQuestionResponse.present(question,
                    shown.getOptionIds().stream().map(options::get).toList(), true);
        }).toList();
    }

    /** Pre-shuffle submissions used one index into the immutable original option list. */
    static List<QuizSubmissionAnswerResponse> legacyAnswers(List<QuizQuestionResponse> questions,
                                                            List<QuizSubmissionAnswerResponse> answers) {
        var byId = new HashMap<String, QuizQuestionResponse>();
        for (var q : questions) byId.put(q.getId(), q);
        var result = new ArrayList<QuizSubmissionAnswerResponse>();
        for (var answer : answers) {
            if (answer == null) continue;
            var q = byId.get(answer.getQuestionId());
            if (q == null) continue;
            if (answer.getSelectedOptionIds() != null) {
                result.add(answer);
                continue;
            }
            var index = answer.getSelectedIndex();
            if (index != null && (index < 0 || index >= q.getOptions().size())) continue;
            result.add(new QuizSubmissionAnswerResponse(q.getId(), index, index == null ? List.of() :
                    List.of(q.getOptions().get(index).getId())));
        }
        return result;
    }

    /** Full snapshots also record clearing the last selection. Normalize order for replay checks. */
    static List<QuizSubmissionAnswerResponse> normalize(List<QuizQuestionResponse> questions,
                                                        List<QuizAnswerRequest> answers) {
        Map<String, Set<String>> byQuestion = new LinkedHashMap<>();
        for (var answer : answers) {
            var selected = answer.getSelectedOptionIds();
            if (answer.getSelectedIndex() != null || selected == null)
                throw ApplicationException.validationFailed("Hãy gửi lựa chọn bằng mã trong đề đã cấp.");
            if (byQuestion.putIfAbsent(answer.getQuestionId(), new HashSet<>(selected)) != null
                    || byQuestion.get(answer.getQuestionId()).size() != selected.size())
                throw ApplicationException.validationFailed("Câu hỏi hoặc lựa chọn bị trùng.");
        }
        var result = new ArrayList<QuizSubmissionAnswerResponse>();
        for (var question : questions) {
            var selected = byQuestion.remove(question.getId());
            if (selected == null) selected = Set.of();
            var ids = question.getOptions().stream().map(QuizOptionResponse::getId).toList();
            if (!ids.containsAll(selected))
                throw ApplicationException.validationFailed("Lựa chọn không thuộc câu hỏi.");
            // The old instructor reports expect the original index for a single selection.
            var stable = ids.stream().filter(selected::contains).toList();
            result.add(new QuizSubmissionAnswerResponse(question.getId(),
                    stable.size() == 1 ? ids.indexOf(stable.getFirst()) : null, stable));
        }
        if (!byQuestion.isEmpty()) throw ApplicationException.validationFailed("Câu hỏi không thuộc quiz.");
        return result;
    }

    static QuizSubmissionResponse grade(String attemptId, String quizId, String submittedAt, String reason,
                                         List<QuizQuestionResponse> questions,
                                         List<QuizSubmissionAnswerResponse> answers) {
        int correct = 0, earned = 0, total = 0;
        var choices = new HashMap<String, Set<String>>();
        for (var answer : answers) choices.put(answer.getQuestionId(), Set.copyOf(answer.getSelectedOptionIds()));
        for (var question : questions) {
            total += question.getPoints();
            if (!question.getCorrectOptionIds().isEmpty() &&
                    Set.copyOf(question.getCorrectOptionIds()).equals(choices.get(question.getId()))) {
                correct++;
                earned += question.getPoints();
            }
        }
        if (total <= 0) throw ApplicationException.resourceConflict("Quiz thiếu dữ liệu để tính điểm.");
        int legacyPercent = (int) Math.round(earned * 100.0 / total);
        return new QuizSubmissionResponse(attemptId, quizId, submittedAt, answers, correct, questions.size(),
                legacyPercent, earned, total, null, reason);
    }
}
