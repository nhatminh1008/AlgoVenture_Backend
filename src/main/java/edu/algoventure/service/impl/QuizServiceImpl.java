package edu.algoventure.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import edu.algoventure.domain.ClassroomDeadline;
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
import jakarta.validation.Validator;

import java.util.*;
import java.util.regex.Pattern;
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
    private static final String INVALID_CONTENT = "Hãy kiểm tra lại nội dung quiz.";
    private static final String DUPLICATE_CHOICE = "các lựa chọn không được trùng nhau.";
    private static final Pattern EDGE_WHITESPACE = Pattern.compile("^[\\s\\p{Z}\\uFEFF]+|[\\s\\p{Z}\\uFEFF]+$");

    private final QuizRepository quizzes;
    private final QuizTemplateRepository templates;
    private final EnrollmentRepository enrollments;
    private final PortalService portal;
    private final AuditService auditService;
    private final Validator validator;

    private void validate(SaveQuizRequest request) {
        boolean publishing = request.getStatus() == QuizStatus.PUBLISHED;
        validateDeadline(request.getDue(), request.getDueTime(), publishing);
        if (request.getStatus() == QuizStatus.CLOSED)
            throw ApplicationException.validationFailed("Hãy dùng thao tác đóng bài đã công bố.");
        validateContent(request.getTitle(), request.getQuestions());
    }

    private void validateDeadline(LocalDate due, LocalTime dueTime, boolean publishing) {
        if (dueTime != null && due == null)
            throw ApplicationException.validationFailed("Select a date before setting a deadline time.",
                    Map.of("due", "Hãy chọn ngày trước khi đặt giờ hết hạn."));
        var now = Instant.now();
        if (publishing && ClassroomDeadline.expired(due, dueTime, now)) {
            var fields = ClassroomDeadline.expired(due, now)
                    ? Map.of("due", "Ngày hết hạn đã qua. Hãy chọn hôm nay hoặc một ngày sau đó.")
                    : Map.of("dueTime", "Giờ hết hạn phải sau thời điểm hiện tại (UTC+7).");
            throw ApplicationException.validationFailed("The deadline must be in the future.", fields);
        }
    }

    private void validateContent(String title, List<QuizQuestionRequest> questions) {
        Map<String, String> fields = new LinkedHashMap<>();
        if (trimText(title).isEmpty()) fields.put("title", "Tên bộ câu hỏi cần có từ 1 đến 100 ký tự.");
        if (questions.isEmpty()) fields.put("questions", "Thêm ít nhất một câu hỏi.");
        Set<String> ids = new HashSet<>();
        for (int index = 0; index < questions.size(); index++) {
            var question = questions.get(index);
            String path = "questions[" + index + "]";
            if (trimText(question.getId()).isEmpty() || !ids.add(question.getId()))
                fields.put(path + ".id", "mã câu hỏi không hợp lệ.");
            if (trimText(question.getPrompt()).isEmpty())
                fields.put(path + ".prompt", "nhập nội dung câu hỏi.");

            Set<String> optionIds = new HashSet<>();
            Map<String, String> labels = new HashMap<>();
            for (int optionIndex = 0; optionIndex < question.getOptions().size(); optionIndex++) {
                var option = question.getOptions().get(optionIndex);
                String optionPath = path + ".options[" + optionIndex + "]";
                if (trimText(option.getId()).isEmpty() || !optionIds.add(option.getId()))
                    fields.put(optionPath + ".id", "lựa chọn không hợp lệ hoặc vượt quá 500 ký tự.");
                String field = optionPath + ".text";
                String label = trimText(option.getText()).toLowerCase(Locale.ROOT);
                if (label.isEmpty()) {
                    fields.put(field, "hãy nhập nội dung cho lựa chọn này.");
                } else {
                    String first = labels.putIfAbsent(label, field);
                    if (first != null) {
                        fields.put(first, DUPLICATE_CHOICE);
                        fields.put(field, DUPLICATE_CHOICE);
                    }
                }
            }
            if (trimText(question.getCorrectOptionId()).isEmpty())
                fields.put(path + ".correctOptionId", "chọn một đáp án đúng.");
            else if (!optionIds.contains(question.getCorrectOptionId()))
                fields.put(path + ".correctOptionId", "đáp án đúng không còn trong các lựa chọn.");
        }
        if (!fields.isEmpty()) throw ApplicationException.validationFailed(INVALID_CONTENT, fields);
    }

    private String trimText(String value) {
        return EDGE_WHITESPACE.matcher(value).replaceAll("");
    }

    private void validateStoredContent(String title, String description, List<QuizQuestionRequest> questions) {
        var violations = validator.validate(new SaveQuizTemplateRequest(title, description, questions));
        if (!violations.isEmpty()) {
            Map<String, String> fields = new TreeMap<>();
            for (var violation : violations)
                fields.putIfAbsent(violation.getPropertyPath().toString(), violation.getMessage());
            throw ApplicationException.validationFailed(INVALID_CONTENT, fields);
        }
        validateContent(title, questions);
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
                        || !trimText(request.getTitle()).equals(quiz.getTitle())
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
            quiz.update(trimText(request.getTitle()), request.getDescription(), request.getStatus(), request.getDue(), questions);
        } else {
            quiz = new Quiz(portal.id(), request.getClassId(), trimText(request.getTitle()), request.getDescription(),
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
        validateContent(request.title(), request.questions());
        String questions = portal.encode(request.questions());
        QuizTemplate template;
        if (id == null) {
            template = templates.save(new QuizTemplate(portal.id(), owner, trimText(request.title()), request.description(), questions));
        } else {
            template = ownedTemplateForWrite(owner, id);
            requireEditableTemplate(template);
            template.update(trimText(request.title()), request.description(), questions);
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
        var template = templates.findByIdAndInstructorId(id, owner).orElseThrow(ResourceNotFoundException::new);
        if (template.getArchivedAt() != null) return;
        template.archive(OffsetDateTime.now(ZoneOffset.UTC));
        auditService.log(owner, "quiz_template.archive");
    }

    @Override
    public QuizResponse deliverTemplate(String owner, String classId, DeliverQuizTemplateRequest request) {
        var classroom = portal.lockOwnedClassForDelivery(classId, owner);
        var template = templates.findByIdAndInstructorId(request.quizTemplateId(), owner).orElseThrow(ResourceNotFoundException::new);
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
        if (template.getArchivedAt() != null) throw new ResourceNotFoundException();
        if (classroom.getArchivedAt() != null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
        validateDeadline(request.due(), request.dueTime(), true);
        validateStoredContent(template.getTitle(), template.getDescription(), questionsOf(template));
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
        validateStoredContent(title, description, decodeQuestions(questions));
        var copy = templates.save(new QuizTemplate(portal.id(), owner, title.substring(0, end) + suffix, description, questions));
        auditService.log(owner, "quiz_template.copy");
        return templateResponse(copy);
    }

    private List<QuizQuestionRequest> questionsOf(QuizTemplate template) {
        return decodeQuestions(template.getQuestions());
    }

    private List<QuizQuestionRequest> decodeQuestions(String questions) {
        return portal.decode(questions, new TypeReference<>() {});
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
        if (quiz.getArchivedAt() != null) return;
        if (classroom.getArchivedAt() != null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
        quiz.archive(OffsetDateTime.now(ZoneOffset.UTC));
        auditService.log(owner, "quiz.archive");
    }
}
