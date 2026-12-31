package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.Value;
import lombok.Setter;
import lombok.experimental.NonFinal;

@Value
public class LearnerAssignmentResponse {
  String id;
  String classroomId;
  String title;
  String description;
  @NonFinal @Setter String dueAt;
  String kind;
  @NonFinal @Setter List<String> lessonIds;
  List<LearnerQuestionResponse> questions;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @NonFinal @Setter Map<String, Map<String, Object>> lessonConfigs;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @NonFinal @Setter List<String> completedLessonIds;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @NonFinal @Setter Map<String, List<Integer>> linkedLevels;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @NonFinal @Setter Map<String, Map<Integer, Double>> stageScores;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  String archivedAt;
  @NonFinal @Setter boolean preciseDeadline;
  @NonFinal @Setter boolean missingScore;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @NonFinal @Setter Integer maxAttempts;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @NonFinal @Setter Boolean allowRetake;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @NonFinal @Setter Map<String, Set<Integer>> startedLessonStages;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) String status;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) String reason;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) Double score;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) Boolean completed;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) Boolean canPlay;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) Integer questionCount;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) Integer durationMinutes;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) Boolean answersPublished;
  @NonFinal @Setter boolean submitOnLeave;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) Boolean quizStarted;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) String quizExpiresAt;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) String quizAttemptId;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) String parentId;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) String parentTitle;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String,List<Integer>> lockedStages;
  // Original progress denominator. A replacement can narrow the playable configuration.
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String,List<Integer>> assignedStages;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) String quizOutcome;
  @NonFinal @Setter @JsonInclude(JsonInclude.Include.NON_NULL) String incidentStatus;

  public LearnerAssignmentResponse(String id, String classroomId, String title, String description, String dueAt,
          String kind, List<String> lessonIds, List<LearnerQuestionResponse> questions,
          Map<String, Map<String, Object>> lessonConfigs, List<String> completedLessonIds,
          Map<String, List<Integer>> linkedLevels, String archivedAt, boolean preciseDeadline,
          Integer maxAttempts, Boolean allowRetake, Map<String, Set<Integer>> startedLessonStages) {
    this.id = id;
    this.classroomId = classroomId;
    this.title = title;
    this.description = description;
    this.dueAt = dueAt;
    this.kind = kind;
    this.lessonIds = lessonIds;
    this.questions = questions;
    this.lessonConfigs = lessonConfigs;
    this.completedLessonIds = completedLessonIds;
    this.linkedLevels = linkedLevels;
    this.archivedAt = archivedAt;
    this.preciseDeadline = preciseDeadline;
    this.maxAttempts = maxAttempts;
    this.allowRetake = allowRetake;
    this.startedLessonStages = startedLessonStages;
  }
}
