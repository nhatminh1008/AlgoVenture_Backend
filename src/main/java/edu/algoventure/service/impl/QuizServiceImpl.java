package edu.algoventure.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.dto.request.QuizOptionRequest;
import edu.algoventure.dto.request.QuizQuestionRequest;
import edu.algoventure.dto.request.SaveQuizRequest;
import edu.algoventure.dto.request.SaveQuizTemplateRequest;
import edu.algoventure.dto.request.DeliverQuizTemplateRequest;
import edu.algoventure.dto.response.QuizRecipientOption;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.dto.response.QuizTemplateResponse;
import edu.algoventure.enums.QuizStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Quiz;
import edu.algoventure.model.QuizTemplate;
import edu.algoventure.model.Enrollment;
import edu.algoventure.repository.EnrollmentRepository;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.repository.QuizTemplateRepository;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.QuizService;

import java.util.*;
import java.util.stream.Collectors;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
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
    private final QuizTemplateRepository templates;
    private final EnrollmentRepository enrollments;
    private final PortalService portal;
    private final AuditService auditService;

    private void validate(SaveQuizRequest request) {
        boolean publishing = request.getStatus() == QuizStatus.PUBLISHED;
        validateDeadline(request.getDue(), request.getDueTime(), publishing);
        if (request.getStatus() == QuizStatus.CLOSED)
            throw ApplicationException.validationFailed("Hãy dùng thao tác đóng bài đã công bố.");
        validateQuestions(request.getQuestions(), publishing);
    }

    private void validateDeadline(LocalDate due, LocalTime dueTime, boolean publishing) {
        if (dueTime != null && due == null)
            throw ApplicationException.validationFailed("Select a date before setting a deadline time.");
        if (publishing && ClassroomDeadline.expired(due, dueTime, Instant.now()))
            throw ApplicationException.validationFailed("The deadline must be in the future.");
    }

    private void validateQuestions(List<QuizQuestionRequest> questions, boolean publishing) {
        if (publishing && questions.isEmpty())
            throw ApplicationException.validationFailed("Thêm ít nhất một câu hỏi.");
        Set<String> ids = new HashSet<>();
        for (QuizQuestionRequest question : questions) {
            if (!ids.add(question.getId())) throw ApplicationException.validationFailed("Mã câu hỏi bị trùng.");
            Set<String> options = new HashSet<>(), labels = new HashSet<>();
            for (QuizOptionRequest option : question.getOptions()) {
                if (!options.add(option.getId())) throw ApplicationException.validationFailed("Mã lựa chọn bị trùng.");
                if (publishing && (option.getText().isBlank() || !labels.add(option.getText().trim().toLowerCase(Locale.ROOT))))
                    throw ApplicationException.validationFailed("Lựa chọn không được trống hoặc trùng nhau.");
            }
            if (!question.getCorrectOptionId().isEmpty() && !options.contains(question.getCorrectOptionId()))
                throw ApplicationException.validationFailed("Đáp án không còn trong các lựa chọn.");
            if (publishing && (question.getPrompt().isBlank() || question.getCorrectOptionId().isBlank()))
                throw ApplicationException.validationFailed("Câu hỏi cần có nội dung và đáp án đúng.");
        }
    }

    public QuizResponse save(String owner, String quizId, SaveQuizRequest request) {
        boolean publishing = request.getStatus() == QuizStatus.PUBLISHED;
        if (publishing) {
            // Match enrollment operations' classroom lock and serialize new publications in this class.
            var classroom = portal.lockOwnedClassForDelivery(request.getClassId(), owner);
            if (classroom.getArchivedAt() != null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
        } else {
            portal.activeOwnedClassForWrite(request.getClassId(), owner);
        }
        String questions = portal.encode(request.getQuestions());
        var requestId = request.getPublishRequestId();
        Set<String> recipients = publishing ? checkedRecipients(request.getRecipientUserIds()) : Set.of();
        if (publishing && requestId != null) {
            var replay = quizzes.findByPublishRequestId(requestId);
            if (replay.isPresent()) {
                var quiz = replay.get();
                if (quiz.getQuizTemplateId() != null || !request.getClassId().equals(quiz.getClassId()) || quizId != null && !quizId.equals(quiz.getId())
                        || !request.getTitle().trim().equals(quiz.getTitle())
                        || !request.getDescription().equals(quiz.getDescription())
                        || !Objects.equals(request.getDue(), quiz.getDue())
                        || !Objects.equals(request.getDueTime(), quiz.getDueTime())
                        || !questions.equals(quiz.getQuestions())
                        || !recipients.equals(portal.decode(quiz.getPublicationRecipients(), new TypeReference<Set<String>>() {})))
                    throw ApplicationException.resourceConflict("Mã giao bài đã được dùng với thông tin khác.");
                return portal.quiz(quiz);
            }
        }
        validate(request);
        if (publishing) requireCurrentLearners(request.getClassId(), recipients);
        Quiz quiz;
        if (quizId != null) {
            quiz = quizzes.findByIdAndClassId(quizId, request.getClassId()).orElseThrow(ResourceNotFoundException::new);
            if (quiz.getArchivedAt() != null) throw ApplicationException.resourceConflict("Bài giao đã lưu trữ.");
            if (quiz.getStatus() != QuizStatus.DRAFT)
                throw ApplicationException.validationFailed("Nội dung đã công bố được giữ nguyên.");
            quiz.update(request.getTitle().trim(), request.getDescription(), request.getStatus(), request.getDue(), questions);
        } else {
            quiz = new Quiz(portal.id(), request.getClassId(), request.getTitle().trim(), request.getDescription(),
                    request.getStatus(), request.getDue(), questions);
        }
        quiz.configureDeadline(request.getDueTime());
        if (publishing) {
            String originalRecipients = requestId == null ? null : portal.encode(recipients.stream().sorted().toList());
            quiz.setPublicationRecipients(recipients, requestId, originalRecipients);
        }
        var saved = quizzes.saveAndFlush(quiz);
        auditService.log(owner, "quiz.save");
        return portal.quiz(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public List<QuizTemplateResponse> templates(String owner) {
        return templates.findAllByInstructorIdAndArchivedAtIsNullOrderByTitleAscIdAsc(owner).stream()
                .map(this::templateResponse).toList();
    }

    @Override
    public QuizTemplateResponse saveTemplate(String owner, String id, SaveQuizTemplateRequest request) {
        validateQuestions(request.questions(), false);
        String questions = portal.encode(request.questions());
        QuizTemplate template;
        if (id == null) {
            template = templates.save(new QuizTemplate(portal.id(), owner, request.title().trim(), request.description(), questions));
        } else {
            template = ownedTemplateForWrite(owner, id);
            requireEditableTemplate(template);
            template.update(request.title().trim(), request.description(), questions);
        }
        auditService.log(owner, "quiz_template.save");
        return templateResponse(template);
    }

    @Override
    public QuizTemplateResponse duplicateTemplate(String owner, String id) {
        var source = ownedTemplateForWrite(owner, id);
        return copyTemplate(owner, source.getTitle(), source.getDescription(), source.getQuestions());
    }

    @Override
    public QuizTemplateResponse copyToLibrary(String owner, String classId, String quizId) {
        portal.ownedClass(classId, owner);
        var quiz = quizzes.findById(quizId).filter(row -> row.getClassId().equals(classId))
                .orElseThrow(ResourceNotFoundException::new);
        if (quiz.getStatus() == QuizStatus.DRAFT) throw new ResourceNotFoundException();
        return copyTemplate(owner, quiz.getTitle(), quiz.getDescription(), quiz.getQuestions());
    }

    @Override
    public void archiveTemplate(String owner, String id) {
        var template = ownedTemplateForWrite(owner, id);
        requireEditableTemplate(template);
        template.archive(OffsetDateTime.now(ZoneOffset.UTC));
        auditService.log(owner, "quiz_template.archive");
    }

    @Override
    public QuizResponse deliverTemplate(String owner, String classId, DeliverQuizTemplateRequest request) {
        var classroom = portal.lockOwnedClassForDelivery(classId, owner);
        var template = ownedTemplateForWrite(owner, request.quizTemplateId());
        var recipients = checkedRecipients(request.recipientUserIds());
        var replay = quizzes.findByPublishRequestId(request.deliveryRequestId());
        if (replay.isPresent()) {
            var quiz = replay.get();
            if (!classId.equals(quiz.getClassId()) || !template.getId().equals(quiz.getQuizTemplateId())
                    || !Objects.equals(request.due(), quiz.getDue()) || !Objects.equals(request.dueTime(), quiz.getDueTime())
                    || !recipients.equals(portal.decode(quiz.getPublicationRecipients(), new TypeReference<Set<String>>() {}))) {
                throw ApplicationException.resourceConflict("Mã giao bài đã được dùng với thông tin khác.");
            }
            return portal.quiz(quiz);
        }
        if (classroom.getArchivedAt() != null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
        validateDeadline(request.due(), request.dueTime(), true);
        validateQuestions(questionsOf(template), true);
        requireCurrentLearners(classId, recipients);
        var quiz = new Quiz(portal.id(), classId, template.getTitle(), template.getDescription(),
                QuizStatus.PUBLISHED, request.due(), template.getQuestions());
        quiz.linkTemplate(template.getId());
        quiz.configureDeadline(request.dueTime());
        quiz.setPublicationRecipients(recipients, request.deliveryRequestId(), portal.encode(recipients.stream().sorted().toList()));
        template.lock(OffsetDateTime.now(ZoneOffset.UTC));
        var saved = quizzes.saveAndFlush(quiz);
        auditService.log(owner, "quiz.deliver");
        return portal.quiz(saved);
    }

    private QuizTemplate ownedTemplateForWrite(String owner, String id) {
        return templates.findByIdAndInstructorIdAndArchivedAtIsNull(id, owner)
                .orElseThrow(ResourceNotFoundException::new);
    }

    private void requireEditableTemplate(QuizTemplate template) {
        if (template.getLockedAt() != null)
            throw ApplicationException.resourceConflict("Đề quiz đã được giao. Hãy nhân bản để chỉnh sửa.");
    }

    private QuizTemplateResponse copyTemplate(String owner, String title, String description, String questions) {
        var suffix = " (bản sao)";
        int end = Math.min(title.length(), 100 - suffix.length());
        if (end < title.length() && Character.isHighSurrogate(title.charAt(end - 1))) end--;
        var copy = templates.save(new QuizTemplate(portal.id(), owner, title.substring(0, end) + suffix,
                description, questions));
        auditService.log(owner, "quiz_template.copy");
        return templateResponse(copy);
    }

    private List<QuizQuestionRequest> questionsOf(QuizTemplate template) {
        return portal.decode(template.getQuestions(), new TypeReference<>() {});
    }

    private QuizTemplateResponse templateResponse(QuizTemplate template) {
        return new QuizTemplateResponse(template.getId(), template.getTitle(), template.getDescription(),
                template.getLockedAt() != null, questionsOf(template));
    }

    @Override
    @Transactional(readOnly = true)
    public List<QuizRecipientOption> recipientOptions(String owner, String classId, String quizId) {
        var classroom = portal.ownedClass(classId, owner);
        var quiz = quizzes.findById(quizId).filter(row -> row.getClassId().equals(classId))
                .orElseThrow(ResourceNotFoundException::new);
        requireSupplementalDeliveryOpen(quiz, classroom.getArchivedAt() != null);
        return enrollments.findClassRoster(classId).stream()
                .map(student -> new QuizRecipientOption(student.getEnrollmentId(), student.getUserId(),
                        student.getName(), student.getEmail(), quiz.includesRecipient(student.getUserId())))
                .toList();
    }

    @Override
    public QuizResponse addRecipients(String owner, String classId, String quizId, List<String> recipientUserIds) {
        var classroom = portal.lockOwnedClassForDelivery(classId, owner);
        var quiz = quizzes.findByIdAndClassId(quizId, classId).orElseThrow(ResourceNotFoundException::new);
        requireSupplementalDeliveryOpen(quiz, classroom.getArchivedAt() != null);
        Set<String> recipients = checkedRecipients(recipientUserIds);
        requireCurrentLearners(classId, recipients);
        if (quiz.addRecipients(recipients)) {
            quizzes.flush();
            auditService.log(owner, "quiz.add_recipients");
        }
        return portal.quiz(quiz);
    }

    private void requireSupplementalDeliveryOpen(Quiz quiz, boolean archivedClass) {
        if (archivedClass || quiz.getArchivedAt() != null || quiz.getStatus() != QuizStatus.PUBLISHED
                || ClassroomDeadline.expired(quiz.getDue(), quiz.getDueTime(), Instant.now()))
            throw ApplicationException.resourceConflict("The quiz or classroom is no longer open for delivery.");
        if (!quiz.isRecipientScoped())
            throw ApplicationException.resourceConflict("This quiz is already available to the whole class.");
    }

    private void requireCurrentLearners(String classId, Set<String> recipients) {
        if (!enrollments.findLearnerEnrollmentsByClassIdIn(List.of(classId)).stream()
                .map(Enrollment::getUserId).collect(Collectors.toSet()).containsAll(recipients))
            throw ApplicationException.resourceConflict("Some selected students are no longer in this class. Review the recipient list.");
    }

    private Set<String> checkedRecipients(List<String> selected) {
        if (selected == null || selected.isEmpty()) throw ApplicationException.validationFailed("Select at least one student.");
        var recipients = new HashSet<>(selected);
        if (recipients.size() != selected.size()) throw ApplicationException.validationFailed("The recipient list contains duplicates.");
        return recipients;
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
