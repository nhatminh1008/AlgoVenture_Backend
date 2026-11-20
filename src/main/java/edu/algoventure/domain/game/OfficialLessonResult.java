package edu.algoventure.domain.game;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.enums.GameDifficulty;

import java.util.List;

/** Formulas used by the Unity lesson result screens, applied to server-verified inputs. */
public final class OfficialLessonResult {
    private OfficialLessonResult() {}

    public record Value(Integer score, int stars) {}

    public static Value grade(String lesson, GameDifficulty difficulty, JsonNode issued,
                              List<GameplayActionRequest> proof, int mistakes, int finalRoundMistakes,
                              long elapsedMs, int limitSeconds) {
        int moves = proof.size();
        Integer score = switch (lesson) {
            case "selection" -> moves * 250;
            case "merge", "stack-push", "stack-pop", "stack-peek", "queue-enqueue", "queue-dequeue", "queue-peek" ->
                    points(moves * 100, mistakes, 25);
            case "stack-mixed", "queue-mixed" ->
                    points(issued.hasNonNull("goal") || issued.hasNonNull("sortOrder") ? switch (difficulty) {
                        case EASY -> 300;
                        case MEDIUM -> 500;
                        case HARD -> 1200;
                    } : moves * 100, mistakes, 25);
            case "quick" -> points((issued.path("input").size() + count(proof, "pivot")) * 100, mistakes, 25);
            case "linear" -> 100;
            case "binary" -> points(switch (difficulty) {
                case EASY -> 100;
                case MEDIUM -> 200;
                case HARD -> 300;
            }, mistakes, 10);
            case "tree-basics", "bst-search", "bst-insert", "bst-delete" -> points(1000, finalRoundMistakes, 25);
            case "tree-dfs", "tree-bfs" -> issued.path("sizes").get(issued.path("sizes").size() - 1).asInt() * 100;
            case "bfs", "dfs" -> count(proof, "visit") * 100;
            case "dijkstra" -> points(1000, mistakes, 25);
            default -> null;
        };
        return new Value(score, LessonTiming.stars(elapsedMs, limitSeconds * 1000L, mistakes));
    }

    public static boolean supports(String lesson) {
        return hasPoints(lesson) || MatrixTrace.supports(lesson) || LinkedStructureTrace.supports(lesson)
                || "linked-traversal".equals(lesson) || "linked-search".equals(lesson)
                || "bubble".equals(lesson) || "graph-basics".equals(lesson);
    }

    public static boolean hasPoints(String lesson) {
        return LessonConfiguration.hasScoreThresholds(lesson) || CollectionTrace.supports(lesson)
                || "bfs".equals(lesson) || "dfs".equals(lesson) || "dijkstra".equals(lesson);
    }

    public static boolean deterministic(String lesson) {
        return switch (lesson) {
            case "selection", "linear", "tree-dfs", "tree-bfs" -> true;
            default -> false;
        };
    }

    private static int points(int base, int mistakes, int penalty) {
        return Math.max(0, base - mistakes * penalty);
    }

    private static int count(List<GameplayActionRequest> proof, String action) {
        return (int) proof.stream().filter(step -> action.equals(step.action())).count();
    }
}
