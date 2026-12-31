package edu.algoventure.service.impl;

import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.domain.game.SortOrder;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.request.AssignmentLessonConfigRequest;
import edu.algoventure.dto.request.DeliverAssignmentRequest;
import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveAssignmentTemplateRequest;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.AssignmentTemplateResponse;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Assignment;
import edu.algoventure.model.Algorithm;
import edu.algoventure.model.AssignmentTemplate;
import edu.algoventure.model.AssignmentTemplateAlgorithm;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.AssignmentTemplateRepository;
import edu.algoventure.repository.EnrollmentRepository;
import edu.algoventure.service.AssignmentService;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.ClassroomLifecycle;
import edu.algoventure.service.ClassroomSubmissionLocks;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class AssignmentServiceImpl implements AssignmentService {
  private static final int MAX_TITLE_LENGTH = 100;
  private static final Pattern TITLE_EDGE_SPACE = Pattern.compile("(?U)^\\s+|\\s+$");
  private final AssignmentRepository assignments;
  private final AssignmentTemplateRepository assignmentTemplates;
  private final AlgorithmRepository algorithms;
  private final EnrollmentRepository enrollments;
  private final PortalService portal;
  private final ClassroomLifecycle lifecycle;
  private final ClassroomSubmissionLocks submissions;
  private final AuditService auditService;

  @Override
  public void close(String owner, String assignmentId) {
    var classroom = portal.ownedAssignmentClassForWrite(assignmentId, owner);
    var assignment = assignments.findByIdAndClassId(assignmentId, classroom.getId()).orElseThrow(ResourceNotFoundException::new);
    if (classroom.getArchivedAt() != null || assignment.getArchivedAt() != null)
      throw ApplicationException.resourceConflict("Lớp hoặc bài giao đã lưu trữ.");
    if (assignment.getStatus() == AssignmentStatus.CLOSED) return;
    if (assignment.getStatus() != AssignmentStatus.ACTIVE) {
      throw ApplicationException.resourceConflict("Chỉ có thể đóng bài đã giao.");
    }
    assignment.close();
    auditService.log(owner, "assignment.close");
  }

  @Override
  public void archive(String owner, String assignmentId) {
    var classroom = portal.ownedAssignmentClassForWrite(assignmentId, owner);
    var assignment = assignments.findByIdAndClassId(assignmentId, classroom.getId()).orElseThrow(ResourceNotFoundException::new);
    if (classroom.getLockedAt()!=null) throw ApplicationException.classroomLocked();
    if (assignment.getArchivedAt() != null) return;
    if (classroom.getArchivedAt() != null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
    if (assignment.getStatus() == AssignmentStatus.ACTIVE)
      throw ApplicationException.resourceConflict("Hãy đóng hoặc hủy bài trước khi lưu trữ.");
    submissions.requireSettledAssignment(assignmentId);
    assignment.archive(OffsetDateTime.now(ZoneOffset.UTC));
    auditService.log(owner, "assignment.archive");
  }

  public AssignmentResponse save(String owner, String assignmentId, SaveAssignmentRequest request) {
    portal.activeOwnedClassForWrite(request.getClassId(), owner);
    var configs = validateAlgorithms(request.getLessonIds(), request.getLessonConfigs());
    boolean delivering = request.getStatus() == AssignmentStatus.ACTIVE;
    if (request.getDueTime() != null && request.getDue() == null)
      throw ApplicationException.validationFailed("Select a date before setting a deadline time.");
    if (delivering) lifecycle.requireWritable(request.getClassId());
    if (delivering) requireFutureDeadline(request.getDue(), request.getDueTime());
    if (request.getStatus() == AssignmentStatus.CLOSED) throw ApplicationException.validationFailed("Chỉ có thể lưu bản nháp hoặc giao bài.");
    var lessonRows = delivering ? requirePublished(request.getLessonIds()) : algorithms.findAllById(configs.keySet());
    validateStartingOrder(configs, lessonRows, false);
    var recipientUserIds = delivering ? enrollments.findLearnerIds(request.getClassId()) : Set.<String>of();
    Assignment assignment;
    if (assignmentId != null) {
      assignment = assignments.findByIdAndClassId(assignmentId, request.getClassId()).orElseThrow(ResourceNotFoundException::new);
      if (assignment.getArchivedAt() != null) throw ApplicationException.resourceConflict("Bài giao đã lưu trữ.");
      if (assignment.getStatus() != AssignmentStatus.DRAFT) throw ApplicationException.validationFailed("Chỉ có thể sửa bản nháp.");
      var template = ownedTemplate(owner, assignment.getAssignmentTemplate().getId());
      updateTemplate(template, request.getTitle(), request.getDescription(), request.getLessonIds(), configs);
      assignment.updateDraft(request.getStatus(), request.getDue(), recipientUserIds);
    } else {
      var template = assignmentTemplates.save(new AssignmentTemplate(portal.id(), owner, trimTitle(request.getTitle()),
          request.getDescription(), portal.encode(request.getLessonIds()), portal.encode(configs)));
      assignment = assignments.save(new Assignment(portal.id(), request.getClassId(), template, request.getStatus(),
          request.getDue(), recipientUserIds, null));
    }
    assignment.configureDeadline(request.getDueTime());
    if (delivering) {
      assignment.getAssignmentTemplate().lock(OffsetDateTime.now(ZoneOffset.UTC));
      snapshotStartingOrder(assignment, configs, lessonRows);
    }
    auditService.log(owner, "assignment.save");
    return portal.assignment(assignment);
  }

  @Override
  @Transactional(readOnly = true)
  public List<AssignmentTemplateResponse> templates(String instructorId) {
    return assignmentTemplates.findAllByInstructorIdAndArchivedAtIsNullOrderByTitleAscIdAsc(instructorId).stream()
        .map(this::templateResponse).toList();
  }

  @Override
  public AssignmentTemplateResponse saveTemplate(String instructorId, String assignmentTemplateId, SaveAssignmentTemplateRequest request) {
    var configs = validateAlgorithms(request.algorithmIds(), request.algorithmConfigs());
    validateStartingOrder(configs, algorithms.findAllById(configs.keySet()), false);
    if (assignmentTemplateId == null) {
      return templateResponse(assignmentTemplates.save(new AssignmentTemplate(portal.id(), instructorId, trimTitle(request.title()),
          request.description(), portal.encode(request.algorithmIds()), portal.encode(configs))));
    }
    var template = ownedTemplate(instructorId, assignmentTemplateId);
    updateTemplate(template, request.title(), request.description(), request.algorithmIds(), configs);
    return templateResponse(template);
  }

  @Override
  public AssignmentTemplateResponse duplicateTemplate(String instructorId, String assignmentTemplateId) {
    var source = ownedTemplate(instructorId, assignmentTemplateId);
    String title;
    int number = 1;
    do {
      String suffix = number == 1 ? " (bản sao)" : " (bản sao " + number + ")";
      int baseLength = Math.min(source.getTitle().codePointCount(0, source.getTitle().length()), MAX_TITLE_LENGTH - suffix.length());
      title = source.getTitle().substring(0, source.getTitle().offsetByCodePoints(0, baseLength)) + suffix;
      number++;
    } while (assignmentTemplates.activeTitleExists(instructorId, title));
    return templateResponse(assignmentTemplates.save(new AssignmentTemplate(portal.id(), instructorId, title,
        source.getDescription(), source.getLessonIds(), source.getLessonConfigs())));
  }

  @Override
  public void removeTemplate(String instructorId, String assignmentTemplateId) {
    var template = assignmentTemplates.findByIdAndInstructorId(assignmentTemplateId, instructorId)
        .orElseThrow(ResourceNotFoundException::new);
    if (template.getArchivedAt() != null) return;
    if (assignments.existsByAssignmentTemplate_IdAndStatusAndArchivedAtIsNull(assignmentTemplateId, AssignmentStatus.DRAFT))
      throw ApplicationException.resourceConflict("Hãy xóa bản nháp đang dùng bộ thử thách này trong lớp trước.");
    template.archive(OffsetDateTime.now(ZoneOffset.UTC));
    auditService.log(instructorId, "assignment.template.archive");
  }

  @Override
  @Transactional(readOnly = true)
  public Set<String> deliveredRecipientIds(String instructorId, String classroomId, String templateId) {
    portal.ownedClass(classroomId, instructorId);
    if (!assignmentTemplates.existsByIdAndInstructorIdAndArchivedAtIsNull(templateId, instructorId))
      throw new ResourceNotFoundException();
    // New deliveries are independent. Supplemental recipients belong to the original delivery.
    return Set.of();
  }

  @Override
  public AssignmentResponse deliver(String instructorId, String classroomId, DeliverAssignmentRequest request) {
    var classroom = portal.lockOwnedClassForDelivery(classroomId, instructorId);
    var template = assignmentTemplates.findByIdAndInstructorId(request.assignmentTemplateId(), instructorId)
        .orElseThrow(ResourceNotFoundException::new);
    var recipientUserIds = new HashSet<>(request.recipientUserIds());
    String intent=portal.encode(List.of(request.due().toString(),Objects.toString(request.dueTime(),""),
            request.recipientUserIds().stream().sorted().toList()));
    var existing = assignments.findByDeliveryRequestId(request.deliveryRequestId());
    if (existing.isPresent()) {
      var assignment = existing.get();
      if (!classroomId.equals(assignment.getClassId()) || !template.getId().equals(assignment.getAssignmentTemplate().getId())
          || (assignment.getOriginalDelivery()!=null
              ? !intent.equals(assignment.getOriginalDelivery())
              : !request.due().equals(assignment.getDue()) || !Objects.equals(request.dueTime(), assignment.getDueTime())
                || !recipientUserIds.equals(assignment.getRecipientUserIds()))) {
        throw ApplicationException.resourceConflict("Mã giao bài đã được dùng với thông tin khác.");
      }
      return portal.assignment(assignment);
    }
    if (template.getArchivedAt() != null) throw new ResourceNotFoundException();
    if (classroom.getArchivedAt() != null)
      throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
    lifecycle.requireWritable(classroomId);
    requireFutureDeadline(request.due(), request.dueTime());
    if (recipientUserIds.isEmpty() || recipientUserIds.size() != request.recipientUserIds().size()
        || !enrollments.findLearnerIds(classroomId).containsAll(recipientUserIds)) {
      throw ApplicationException.validationFailed("Hãy chọn sinh viên hiện thuộc lớp để giao bài.");
    }
    if (template.getAlgorithms().isEmpty())
      throw ApplicationException.validationFailed("Bộ thử thách cần có ít nhất một thuật toán.");
    var lessonIds = template.getAlgorithms().stream().map(AssignmentTemplateAlgorithm::getAlgorithmId).toList();
    var lessonRows = requirePublished(lessonIds);
    Map<String, AssignmentLessonConfigRequest> configs = portal.decode(template.getLessonConfigs(), new TypeReference<>() {});
    String snapshot = sortedLessonConfigsSnapshot(configs, lessonRows);
    template.lock(OffsetDateTime.now(ZoneOffset.UTC));
    var assignment = new Assignment(portal.id(), classroomId, template, AssignmentStatus.ACTIVE,
        request.due(), recipientUserIds, request.deliveryRequestId());
    if (snapshot != null) assignment.snapshotLessonConfigs(snapshot);
    assignment.rememberDelivery(intent);
    assignment.configureDeadline(request.dueTime());
    assignments.saveAndFlush(assignment);
    auditService.log(instructorId, "assignment.deliver");
    return portal.assignment(assignment);
  }

  private static void requireFutureDeadline(LocalDate due, LocalTime dueTime) {
    if (due == null) throw ApplicationException.validationFailed("Hãy đặt hạn hoàn thành trước khi giao bài.");
    var now = Instant.now();
    if (ClassroomDeadline.expired(due, dueTime, now)) {
      var fields = ClassroomDeadline.expired(due, now)
          ? Map.of("due", "Ngày hết hạn đã qua. Hãy chọn hôm nay hoặc một ngày sau đó.")
          : Map.of("dueTime", "Giờ hết hạn phải sau thời điểm hiện tại (UTC+7).");
      throw ApplicationException.validationFailed("Hạn hoàn thành không thể ở quá khứ.", fields);
    }
  }

  private List<Algorithm> requirePublished(List<String> lessonIds) {
    var lessons = algorithms.lockForDelivery(lessonIds);
    var published = new HashSet<String>();
    lessons.stream()
        .filter(lesson -> lesson.getStatus() == AlgorithmStatus.PUBLISHED)
        .forEach(lesson -> published.add(lesson.getId()));
    var unavailable = lessonIds.stream().filter(id -> !published.contains(id)).toList();
    if (!unavailable.isEmpty()) {
      throw ApplicationException.validationFailed("Chưa thể giao bộ thử thách. Thuật toán đang bảo trì hoặc không khả dụng: "
          + String.join(", ", unavailable));
    }
    return lessons;
  }

  private void snapshotStartingOrder(Assignment assignment, Map<String, AssignmentLessonConfigRequest> configs,
      List<Algorithm> lessons) {
    String snapshot = sortedLessonConfigsSnapshot(configs, lessons);
    if (snapshot != null) assignment.snapshotLessonConfigs(snapshot);
  }

  private String sortedLessonConfigsSnapshot(Map<String, AssignmentLessonConfigRequest> configs, List<Algorithm> lessons) {
    validateStartingOrder(configs, lessons, true);
    var fixed = new LinkedHashMap<>(configs);
    for (Algorithm lesson : lessons) {
      var config = fixed.computeIfAbsent(lesson.getId(), key -> {
        var defaults = new AssignmentLessonConfigRequest();
        if(LessonConfiguration.isSearchOrGraph(key))
          defaults.setDifficulty(LessonConfiguration.assignedSearchOrGraphDifficulty(key,null));
        return defaults;
      });
      if (config.getTimeLimitSeconds() == null) config.setTimeLimitSeconds(300);
      if (SortOrder.supports(lesson.getId()) && config.getSortOrder() == null)
        config.setSortOrder(SortOrder.policy(LessonConfiguration.from(
            portal.decode(lesson.getConfig(), JsonNode.class)).sortOrder()));
    }
    return portal.encode(fixed);
  }

  private boolean validateStartingOrder(Map<String, AssignmentLessonConfigRequest> configs, List<Algorithm> lessons,
      boolean freezeInheritedPolicy) {
    var errors = new LinkedHashMap<String, String>();
    boolean changed = false;
    for (var lesson : lessons) {
      String id = lesson.getId();
      var config = configs.get(id);
      if (!SortOrder.supports(id) || config == null || config.getInput() == null) continue;
      String policy = SortOrder.policy(config.getSortOrder() == null
          ? LessonConfiguration.from(portal.decode(lesson.getConfig(), JsonNode.class)).sortOrder()
          : config.getSortOrder());
      if (SortOrder.alreadySorted(config.getInput(), policy)) {
        errors.put("algorithmConfigs." + id + ".input", switch (policy) {
          case "ascending" -> "Dãy đã được sắp xếp tăng dần. Hãy đổi thứ tự các số hoặc để trống.";
          case "descending" -> "Dãy đã được sắp xếp giảm dần. Hãy đổi thứ tự các số hoặc để trống.";
          default -> "Dãy đã được sắp xếp theo một chiều. Hãy xáo trộn các số hoặc để trống.";
        });
      } else if (freezeInheritedPolicy && config.getSortOrder() == null) {
        config.setSortOrder(policy);
        changed = true;
      }
    }
    if (!errors.isEmpty()) {
      throw ApplicationException.validationFailed("Hãy sửa chuỗi số ban đầu của bộ thử thách.", errors);
    }
    return changed;
  }

  private AssignmentTemplate ownedTemplate(String instructorId, String assignmentTemplateId) {
    return assignmentTemplates.findByIdAndInstructorId(assignmentTemplateId, instructorId)
        .filter(template -> template.getArchivedAt() == null)
        .orElseThrow(ResourceNotFoundException::new);
  }

  private void updateTemplate(AssignmentTemplate template, String title, String description,
      List<String> algorithmIds, Map<String, AssignmentLessonConfigRequest> configs) {
    if (template.getLockedAt() != null)
      throw ApplicationException.resourceConflict("Bộ thử thách đã được giao. Hãy nhân bản để chỉnh sửa.");
    template.update(trimTitle(title), description, portal.encode(algorithmIds), portal.encode(configs));
  }

  private String trimTitle(String title) {
    String trimmed = TITLE_EDGE_SPACE.matcher(title).replaceAll("");
    if (trimmed.isEmpty()) throw ApplicationException.validationFailed("Hãy nhập tên bộ thử thách.");
    return trimmed;
  }

  private AssignmentTemplateResponse templateResponse(AssignmentTemplate template) {
    return new AssignmentTemplateResponse(template.getId(), template.getTitle(), template.getDescription(),
        template.getLockedAt() != null, portal.decode(template.getLessonIds(), new TypeReference<>() {}),
        portal.decode(template.getLessonConfigs(), new TypeReference<>() {}));
  }

  private Map<String, AssignmentLessonConfigRequest> validateAlgorithms(List<String> algorithmIds,
      Map<String, AssignmentLessonConfigRequest> requestedConfigs) {
    Set<String> lessons = new HashSet<>();
    portal.catalog().algorithmTopics().forEach(topic -> topic.path("lessons")
        .forEach(lesson -> lessons.add(lesson.get(0).asText())));
    if (new HashSet<>(algorithmIds).size() != algorithmIds.size() || !lessons.containsAll(algorithmIds))
      throw ApplicationException.validationFailed("Hãy chọn các bài học hiện hành, không trùng nhau.");
    var configs = requestedConfigs == null ? Map.<String, AssignmentLessonConfigRequest>of() : requestedConfigs;
    if (!algorithmIds.containsAll(configs.keySet())) {
      throw ApplicationException.validationFailed("Chỉ được cấu hình các bài đã chọn.");
    }
    if (configs.entrySet().stream().anyMatch(entry -> entry.getValue().getInput() != null
        && (!AssignmentService.supportsCustomGameplay(entry.getKey())
            || CollectionTrace.supports(entry.getKey()) && !CollectionTrace.supportsCustomInput(entry.getKey())))) {
      throw ApplicationException.validationFailed("Dữ liệu ban đầu dạng dãy số chỉ hỗ trợ cho bài sắp xếp và Stack.");
    }
    if (configs.entrySet().stream().anyMatch(entry -> entry.getValue().getSortOrder() != null
        && !SortOrder.supports(entry.getKey())))
      throw ApplicationException.validationFailed("Chiều sắp xếp chỉ áp dụng cho các bài sắp xếp.");
    configs.forEach((lesson, config) -> {
      if (config.getStages()!=null) {
        if (config.getInput()!=null || CollectionTrace.singleOperation(lesson))
          throw ApplicationException.validationFailed("Bài nhập dãy tay hoặc thao tác đơn không có nhiều chặng.");
        var stages=config.getStages().stream()
            .sorted(java.util.Comparator.comparingInt(AssignmentLessonConfigRequest.Stage::stage))
            .map(s->new AssignmentLessonConfigRequest.Stage(s.stage(),s.timeLimitSeconds()==null?300:s.timeLimitSeconds())).toList();
        if (stages.isEmpty() || stages.stream().map(AssignmentLessonConfigRequest.Stage::stage).distinct().count()!=stages.size())
          throw ApplicationException.validationFailed("Các chặng phải khác nhau.");
        config.setStages(stages);
        config.setDifficulty(GameDifficulty.values()[stages.getFirst().stage()-1]);
        config.setTimeLimitSeconds(stages.getFirst().timeLimitSeconds());
      }
      if (CollectionTrace.singleOperation(lesson)) config.setDifficulty(GameDifficulty.EASY);
      if (config.getInput()!=null) config.setDifficulty(null);
    });
    return configs;
  }
}
