package edu.algoventure.service.impl;

import edu.algoventure.dto.request.QuizOptionRequest;
import edu.algoventure.dto.request.QuizQuestionRequest;
import edu.algoventure.dto.request.SaveQuizRequest;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.enums.QuizStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Quiz;
import edu.algoventure.model.QuizMaterial;
import edu.algoventure.repository.MaterialRepository;
import edu.algoventure.repository.QuizMaterialRepository;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.QuizService;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class QuizServiceImpl implements QuizService {
    private final MaterialRepository materials;
    private final QuizRepository quizzes;
    private final QuizMaterialRepository quizMaterials;
    private final PortalService portal;
    private final AuditService auditService;

    public void validate(SaveQuizRequest request) {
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
        if (new HashSet<>(request.getMaterialIds()).size() != request.getMaterialIds().size())
            throw ApplicationException.validationFailed("Tài liệu bị trùng.");
        for (String materialId : request.getMaterialIds())
            if (materials.findByIdAndClassId(materialId, request.getClassId()).isEmpty())
                throw ApplicationException.validationFailed("Tài liệu không thuộc lớp này.");
    }

    public QuizResponse save(String owner, String quizId, SaveQuizRequest request) {
        portal.ownedClass(request.getClassId(), owner);
        validate(request);
        if (quizId != null) {
            var entity = quizzes.findByIdAndClassId(quizId, request.getClassId()).orElseThrow(ResourceNotFoundException::new);
            if (entity.getStatus() != QuizStatus.DRAFT) throw ApplicationException.validationFailed("Nội dung đã công bố được giữ nguyên.");
            entity.update(request.getTitle().trim(), request.getDescription(), request.getStatus(), request.getDue(), portal.encode(request.getQuestions()));
            quizzes.saveAndFlush(entity);
            quizMaterials.deleteByQuizId(quizId);
        } else {
            quizId = portal.id();
            quizzes.saveAndFlush(new Quiz(quizId, request.getClassId(), request.getTitle().trim(), request.getDescription(),
                    request.getStatus(), request.getDue(), portal.encode(request.getQuestions())));
        }
        for (String materialId : request.getMaterialIds())
            quizMaterials.save(new QuizMaterial(quizId, materialId));
        quizMaterials.flush();
        auditService.log(owner, "quiz.save");
        return portal.quiz(quizzes.findById(quizId).orElseThrow(ResourceNotFoundException::new));
    }

    public void remove(String owner, String quizId) {
        String classId = quizzes.findById(quizId).map(quiz -> quiz.getClassId()).orElseThrow(ResourceNotFoundException::new);
        portal.ownedClass(classId, owner);
        var quiz = quizzes.findById(quizId).orElseThrow(ResourceNotFoundException::new);
        if (quiz.getStatus() != QuizStatus.DRAFT) throw ApplicationException.validationFailed("Chỉ có thể xóa bản nháp.");
        quizzes.delete(quiz);
        auditService.log(owner, "quiz.delete");
    }
}
