package edu.algoventure.service.impl;

import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.dto.request.QuizOptionRequest;
import edu.algoventure.dto.request.QuizQuestionRequest;
import edu.algoventure.dto.request.SaveQuizRequest;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.enums.QuizStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Quiz;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.QuizService;

import java.util.*;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class QuizServiceImpl implements QuizService {
    private final QuizRepository quizzes;
    private final PortalService portal;
    private final AuditService auditService;

    private void validate(SaveQuizRequest request) {
        if (request.getDueTime() != null && request.getDue() == null)
            throw ApplicationException.validationFailed("Select a date before setting a deadline time.");
        if (request.getStatus() == QuizStatus.PUBLISHED && request.getDueTime() != null
                && ClassroomDeadline.expired(request.getDue(), request.getDueTime(), Instant.now()))
            throw ApplicationException.validationFailed("The deadline must be in the future.");
        if (request.getStatus() == QuizStatus.CLOSED)
            throw ApplicationException.validationFailed("Hãy dùng thao tác đóng bài đã công bố.");
        if (request.getStatus() == QuizStatus.PUBLISHED && request.getQuestions().isEmpty())
            throw ApplicationException.validationFailed("Thêm ít nhất một câu hỏi.");
        Set<String> ids = new HashSet<>();
        for (QuizQuestionRequest question : request.getQuestions()) {
            if (!ids.add(question.getId())) throw ApplicationException.validationFailed("Mã câu hỏi bị trùng.");
            Set<String> options = new HashSet<>(), labels = new HashSet<>();
            for (QuizOptionRequest option : question.getOptions()) {
                if (!options.add(option.getId())) throw ApplicationException.validationFailed("Mã lựa chọn bị trùng.");
                if (request.getStatus() == QuizStatus.PUBLISHED && (option.getText().isBlank() || !labels.add(option.getText().trim().toLowerCase(Locale.ROOT))))
                    throw ApplicationException.validationFailed("Lựa chọn không được trống hoặc trùng nhau.");
            }
            if (!question.getCorrectOptionId().isEmpty() && !options.contains(question.getCorrectOptionId()))
                throw ApplicationException.validationFailed("Đáp án không còn trong các lựa chọn.");
            if (request.getStatus() == QuizStatus.PUBLISHED && (question.getPrompt().isBlank() || question.getCorrectOptionId().isBlank()))
                throw ApplicationException.validationFailed("Câu hỏi cần có nội dung và đáp án đúng.");
        }
    }

    public QuizResponse save(String owner, String quizId, SaveQuizRequest request) {
        portal.activeOwnedClassForWrite(request.getClassId(), owner);
        validate(request);
        if (quizId != null) {
            var entity = quizzes.findByIdAndClassId(quizId, request.getClassId()).orElseThrow(ResourceNotFoundException::new);
            if (entity.getArchivedAt() != null) throw ApplicationException.resourceConflict("Bài giao đã lưu trữ.");
            if (entity.getStatus() != QuizStatus.DRAFT)
                throw ApplicationException.validationFailed("Nội dung đã công bố được giữ nguyên.");
            entity.update(request.getTitle().trim(), request.getDescription(), request.getStatus(), request.getDue(), portal.encode(request.getQuestions()));
            entity.configureAttempts(request.getDueTime(), request.getMaxAttempts(), request.getAllowRetake());
            quizzes.saveAndFlush(entity);
        } else {
            quizId = portal.id();
            var entity = new Quiz(quizId, request.getClassId(), request.getTitle().trim(), request.getDescription(),
                    request.getStatus(), request.getDue(), portal.encode(request.getQuestions()));
            entity.configureAttempts(request.getDueTime(), request.getMaxAttempts(), request.getAllowRetake());
            quizzes.saveAndFlush(entity);
        }
        auditService.log(owner, "quiz.save");
        return portal.quiz(quizzes.findById(quizId).orElseThrow(ResourceNotFoundException::new));
    }

    @Override
    public void close(String owner, String quizId) {
        var classroom = portal.ownedQuizClassForWrite(quizId, owner);
        var quiz = quizzes.findByIdAndClassId(quizId, classroom.getId()).orElseThrow(ResourceNotFoundException::new);
        if (classroom.getArchivedAt() != null || quiz.getArchivedAt() != null)
            throw ApplicationException.resourceConflict("Lớp hoặc bài giao đã lưu trữ.");
        if (quiz.getStatus() == QuizStatus.CLOSED) return;
        if (quiz.getStatus() != QuizStatus.PUBLISHED)
            throw ApplicationException.resourceConflict("Chỉ có thể đóng bài đã công bố.");
        quiz.close();
        auditService.log(owner, "quiz.close");
    }

    @Override
    public void remove(String owner, String quizId) {
        var classroom = portal.ownedQuizClassForWrite(quizId, owner);
        var quiz = quizzes.findByIdAndClassId(quizId, classroom.getId()).orElseThrow(ResourceNotFoundException::new);
        if (quiz.getStatus() != QuizStatus.DRAFT)
            throw ApplicationException.validationFailed("Chỉ có thể xóa bản nháp.");
        if (quiz.getArchivedAt() != null) return;
        if (classroom.getArchivedAt() != null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
        quiz.archive(OffsetDateTime.now(ZoneOffset.UTC));
        auditService.log(owner, "quiz.archive");
    }
}
