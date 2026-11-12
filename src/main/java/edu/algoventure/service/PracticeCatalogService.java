package edu.algoventure.service;

import edu.algoventure.domain.game.bubble.BubbleTrace;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

public interface PracticeCatalogService {
  @Getter
  @NoArgsConstructor
  @AllArgsConstructor
  class Exercise {
    private String id;
    private int version;
    private String lessonId;
    private String kcId;
    private String title;
    private String description;
    private String difficulty;
    private List<Integer> input;

    public String getQuestionId() {
      return PracticeCatalogService.questionId(new BubbleTrace(input).snapshot());
    }
  }

  List<Exercise> all();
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
