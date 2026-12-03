package edu.algoventure.service;

import edu.algoventure.domain.game.bubble.BubbleTrace;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

import lombok.Getter;
import lombok.NoArgsConstructor;
import com.fasterxml.jackson.databind.JsonNode;

public interface PracticeCatalogService {
    @Getter
    @NoArgsConstructor
    class Exercise {
        private String id;
        private int version;
        private String lessonId;
        private String kcId;
        private String title;
        private String description;
        private String difficulty;
        private List<Integer> input;
        private String questionId;
        private String candidateKind = "playable_exercise";
        private Integer stage;
        private JsonNode inputSnapshot;
        private JsonNode acceptedActions;
        private String inputProvenance;
        private Boolean inputVerified;

        public Exercise(String id, int version, String lessonId, String kcId, String title,
                        String description, String difficulty, List<Integer> input) {
            this.id = id;
            this.version = version;
            this.lessonId = lessonId;
            this.kcId = kcId;
            this.title = title;
            this.description = description;
            this.difficulty = difficulty;
            this.input = input;
        }

        public static Exercise reviewState(String lessonId, String lessonName, JsonNode evaluation) {
            String question = evaluation.path("questionId").asText();
            var exercise = new Exercise("review-" + question.substring(question.indexOf(':') + 1), 1,
                    lessonId, evaluation.path("kcId").asText(), lessonName + " · Ôn trạng thái",
                    "Ước lượng khả năng chọn đúng thao tác tiếp theo ở trạng thái đã ghi nhận.", null, null);
            exercise.questionId = question;
            exercise.candidateKind = "review_state";
            exercise.stage = evaluation.path("stage").asInt(1);
            exercise.inputSnapshot = evaluation.path("inputSnapshot").deepCopy();
            exercise.acceptedActions = evaluation.path("acceptedActions").deepCopy();
            exercise.inputProvenance = evaluation.path("inputProvenance").asText("not_recorded");
            exercise.inputVerified = evaluation.path("inputVerified").asBoolean(false);
            return exercise;
        }

        public String getQuestionId() {
            return questionId == null ? PracticeCatalogService.questionId(new BubbleTrace(input).snapshot()) : questionId;
        }
    }

    List<Exercise> all();

    List<Exercise> bubbleReviewExercises();

    Exercise get(String id);

    static String questionId(BubbleTrace.Snapshot board) {
        String canonical = board.getItems().stream()
                .map(item -> Integer.toString(item.getValue()))
                .reduce((left, right) -> left + "," + right)
                .orElse("") + "|" + board.getPair() + "|" + board.getEnd() + "|" + board.getPass();
        try {
            return "bubble-board-v1:" + HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
