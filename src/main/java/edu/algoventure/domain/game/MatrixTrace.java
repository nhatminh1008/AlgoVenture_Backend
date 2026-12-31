package edu.algoventure.domain.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.annotation.JsonInclude;
import edu.algoventure.dto.request.GameplayActionRequest;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * Replays matrix gestures against a bounded board, independently of client-reported outcomes.
 */
public final class MatrixTrace {
    private static final Set<String> LESSONS = Set.of("matrix", "matrix-transpose", "matrix-spiral", "matrix-bfs", "matrix-dfs");

    private static final SecureRandom RANDOM = new SecureRandom();
    public record Board(int rows, int columns, int stage, String phase, List<Integer> values, List<Integer> targets,
                        List<Integer> holes, List<Boolean> walls,
                        @JsonInclude(JsonInclude.Include.NON_NULL) MatrixWalkGraph graph) {
    }

    private MatrixTrace() {
    }

    public static boolean supports(String lesson) {
        return LESSONS.contains(lesson);
    }

    public static boolean matchesCourseStage(String lesson, JsonNode input, int stage) {
        if (!supports(lesson) || input == null || stage < 1 || stage > 3 || input.path("stage").asInt() != stage)
            return false;
        int rows = stage == 1 ? 2 : 3;
        int columns = stage == 3 ? 4 : 3;
        String phase = "traverse";
        switch (lesson) {
            case "matrix" -> {
                rows = stage == 3 ? 3 : 2;
                columns = 3;
                phase = switch (stage) {
                    case 1 -> "locate";
                    case 2 -> "place";
                    default -> "traverse";
                };
            }
            case "matrix-transpose" -> {
                int sourceRows = rows;
                rows = columns;
                columns = sourceRows;
                phase = "place";
            }
            case "matrix-bfs", "matrix-dfs" -> {
                if (input.hasNonNull("graph")) {
                    rows = columns = stage == 1 ? 3 : 4;
                    break;
                }
                rows = stage == 1 ? 3 : 4;
                columns = 4;
                Set<Integer> walls = switch (stage) {
                    case 1 -> Set.of(5, 7);
                    case 2 -> Set.of(5, 6, 7, 13);
                    default -> Set.of(5, 7, 9);
                };
                JsonNode reported = input.path("walls");
                if (!reported.isArray() || reported.size() != rows * columns) return false;
                for (int cell = 0; cell < reported.size(); cell++) {
                    if (!reported.get(cell).isBoolean() || reported.get(cell).booleanValue() != walls.contains(cell))
                        return false;
                }
            }
            default -> { }
        }
        return input.path("rows").asInt() == rows && input.path("columns").asInt() == columns
                && phase.equals(input.path("phase").asText()) && validatePrefix(lesson, input, List.of());
    }

    public static List<Board> issue(String lesson) {
        if (!supports(lesson)) throw new IllegalArgumentException("Unsupported Matrix lesson.");
        return IntStream.range(0, 3).mapToObj(round -> createBoard(lesson, round)).toList();
    }

    public static Board issueStage(String lesson, int stage) {
        if (!supports(lesson) || stage < 1 || stage > 3) throw new IllegalArgumentException("Invalid Matrix stage.");
        return createBoard(lesson, stage - 1);
    }

    public static boolean verifiesStage(String lesson, JsonNode board, int stage, List<GameplayActionRequest> actions) {
        return actions != null && !actions.isEmpty() && matchesCourseStage(lesson, board, stage)
                && new GameplayActionRequest("round", stage - 1).equals(actions.getFirst())
                && verifies(lesson, board, actions.subList(1, actions.size()));
    }

    private static Board createBoard(String lesson, int round) {
        boolean rowTraversal = "matrix".equals(lesson);
        boolean transpose = "matrix-transpose".equals(lesson);
        boolean walk = "matrix-bfs".equals(lesson) || "matrix-dfs".equals(lesson);
        int rows = round == 0 || rowTraversal && round == 1 ? 2 : 3;
        int columns = round == 2 && !rowTraversal ? 4 : 3;
        if (transpose) {
            int sourceRows = rows;
            rows = columns;
            columns = sourceRows;
        }
        if (walk) rows = columns = round == 0 ? 3 : 4;
        int count = rows * columns;
        String phase = transpose || rowTraversal && round == 1 ? "place"
                : rowTraversal && round == 0 ? "locate" : "traverse";
        var values = shuffled(IntStream.rangeClosed(1, 99), count);
        var targets = shuffled(IntStream.range(0, count), 3);
        var holes = transpose ? transposeHoles(rows, columns)
                : "place".equals(phase) ? shuffled(IntStream.range(0, count), 3) : List.<Integer>of();
        var walls = Collections.nCopies(count, false);
        var graph = walk ? MatrixWalkGraph.create(count, columns, round, RANDOM) : null;
        return new Board(rows, columns, round + 1, phase, values, targets, holes, walls, graph);
    }

    private static List<Integer> shuffled(IntStream source, int count) {
        var pool = new ArrayList<>(source.boxed().toList());
        Collections.shuffle(pool, RANDOM);
        return List.copyOf(pool.subList(0, count));
    }

    public static boolean verifiesCourse(String lesson, JsonNode boards, List<GameplayActionRequest> actions) {
        if (boards == null || !boards.isArray() || boards.size() != 3 || actions == null) return false;
        int cursor = 0;
        for (int round = 0; round < boards.size(); round++) {
            if (cursor >= actions.size() || !new GameplayActionRequest("round", round).equals(actions.get(cursor++)))
                return false;
            int start = cursor;
            while (cursor < actions.size()) {
                var move = actions.get(cursor);
                if (move == null) return false;
                if ("round".equals(move.action())) break;
                cursor++;
            }
            if (!verifies(lesson, boards.get(round), actions.subList(start, cursor))) return false;
        }
        return cursor == actions.size();
    }

    private static List<Integer> transposeHoles(int rows, int columns) {
        // Rows and columns are the output dimensions.
        return IntStream.range(0, rows * columns).mapToObj(card -> card % rows * columns + card / rows).toList();
    }

    public static boolean validatePrefix(String lesson, JsonNode input, List<GameplayActionRequest> actions) {
        return evaluate(lesson, input, actions).valid();
    }

    public static boolean verifies(String lesson, JsonNode input, List<GameplayActionRequest> actions) {
        var result = evaluate(lesson, input, actions);
        return result.valid() && result.complete();
    }

    record Result(boolean valid, boolean complete) {
    }

    static final Result INVALID = new Result(false, false);

    private static Result evaluate(String lesson, JsonNode input, List<GameplayActionRequest> actions) {
        if (!supports(lesson) || input == null || !input.isObject() || actions == null || actions.size() > 32)
            return INVALID;
        try {
            int rows = integer(input.get("rows")), columns = integer(input.get("columns"));
            if (rows < 1 || rows > 4 || columns < 1 || columns > 4) return INVALID;
            int count = rows * columns;
            String phase = input.path("phase").asText();
            if (actions.stream().anyMatch(a -> a == null || a.index() == null || a.index() < 0
                    || a.target() != null && a.target() < 0)) return INVALID;
            if ("matrix-transpose".equals(lesson) && !"place".equals(phase)
                    || !"matrix".equals(lesson) && !"matrix-transpose".equals(lesson) && !"traverse".equals(phase))
                return INVALID;
            if ("locate".equals(phase)) {
                var targets = indices(input.get("targets"), count);
                if (targets.size() != 3 || new HashSet<>(targets).size() != 3) return INVALID;
                return ordered(actions, targets);
            }
            if ("place".equals(phase)) {
                List<Integer> holes;
                if ("matrix-transpose".equals(lesson)) {
                    holes = transposeHoles(rows, columns);
                    if (input.has("holes") && !indices(input.get("holes"), count).equals(holes)) return INVALID;
                } else {
                    holes = indices(input.get("holes"), count);
                    if (holes.size() != 3) return INVALID;
                }
                if (new HashSet<>(holes).size() != holes.size() || actions.size() > holes.size()) return INVALID;
                var placed = new HashSet<Integer>();
                for (var a : actions) {
                    if (!"place".equals(a.action()) || a.index() >= holes.size() || a.target() == null
                            || !holes.get(a.index()).equals(a.target()) || !placed.add(a.index())) return INVALID;
                }
                return new Result(true, placed.size() == holes.size());
            }
            if (!"traverse".equals(phase)) return INVALID;
            if ("matrix-bfs".equals(lesson) || "matrix-dfs".equals(lesson)) {
                var wallsNode = input.get("walls");
                if (wallsNode == null || !wallsNode.isArray() || wallsNode.size() != count) return INVALID;
                boolean[] walls = new boolean[count];
                for (int i = 0; i < count; i++) {
                    if (!wallsNode.get(i).isBoolean()) return INVALID;
                    walls[i] = wallsNode.get(i).booleanValue();
                }
                if (walls[0] || walls[count - 1]) return INVALID;
                if (input.hasNonNull("graph")) {
                    if (rows < 3 || rows != columns) return INVALID;
                    for (boolean wall : walls) if (wall) return INVALID;
                    return MatrixWalkGraph.replay(actions, MatrixWalkGraph.readNeighbors(input.get("graph"), count, columns),
                            "matrix-dfs".equals(lesson));
                }
                return walk(actions, rows, columns, walls, "matrix-dfs".equals(lesson));
            }
            var order = new ArrayList<Integer>();
            if ("matrix-spiral".equals(lesson)) {
                int top = 0, bottom = rows - 1, left = 0, right = columns - 1;
                while (top <= bottom && left <= right) {
                    for (int c = left; c <= right; c++) order.add(top * columns + c);
                    top++;
                    for (int r = top; r <= bottom; r++) order.add(r * columns + right);
                    right--;
                    if (top <= bottom) {
                        for (int c = right; c >= left; c--) order.add(bottom * columns + c);
                        bottom--;
                    }
                    if (left <= right) {
                        for (int r = bottom; r >= top; r--) order.add(r * columns + left);
                        left++;
                    }
                }
            } else for (int cell = 0; cell < count; cell++) order.add(cell);
            return ordered(actions, order);
        } catch (IllegalArgumentException | IndexOutOfBoundsException invalid) {
            return INVALID;
        }
    }

    private static int integer(JsonNode value) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt())
            throw new IllegalArgumentException();
        return value.intValue();
    }

    private static List<Integer> indices(JsonNode node, int count) {
        if (node == null || !node.isArray() || node.size() > count) throw new IllegalArgumentException();
        var result = new ArrayList<Integer>();
        for (var item : node) {
            int index = integer(item);
            if (index < 0 || index >= count) throw new IllegalArgumentException();
            result.add(index);
        }
        return result;
    }

    private static Result ordered(List<GameplayActionRequest> actions, List<Integer> expected) {
        if (actions.size() > expected.size()) return INVALID;
        for (int i = 0; i < actions.size(); i++) {
            var a = actions.get(i);
            if (!"select".equals(a.action()) || a.target() != null || !expected.get(i).equals(a.index()))
                return INVALID;
        }
        return new Result(true, actions.size() == expected.size());
    }

    private static Result walk(List<GameplayActionRequest> actions, int rows, int columns, boolean[] walls, boolean dfs) {
        int goal = rows * columns - 1;
        var pending = new ArrayList<Integer>();
        pending.add(0);
        boolean[] seen = new boolean[walls.length], done = new boolean[walls.length];
        int[] parents = new int[walls.length];
        Arrays.fill(parents, -1);
        seen[0] = true;
        for (var a : actions) {
            int at = a.index();
            if (!"select".equals(a.action()) || a.target() != null || at >= walls.length || done[goal]
                    || done[at] || walls[at] || pending.isEmpty()) return INVALID;
            if (dfs) {
                if (!pending.contains(at) || parents[at] != parents[pending.getLast()]) return INVALID;
            } else if (at != pending.getFirst()) return INVALID;
            pending.remove(Integer.valueOf(at));
            done[at] = true;
            if (at == goal) continue;
            var neighbors = neighbors(at, rows, columns, walls);
            if (dfs) neighbors = neighbors.reversed();
            for (int next : neighbors) {
                if (dfs ? done[next] : seen[next]) continue;
                if (dfs) pending.remove(Integer.valueOf(next));
                pending.add(next);
                parents[next] = at;
                seen[next] = true;
            }
        }
        return new Result(true, done[goal]);
    }

    private static List<Integer> neighbors(int at, int rows, int columns, boolean[] walls) {
        var result = new ArrayList<Integer>();
        int row = at / columns, column = at % columns;
        if (row > 0 && !walls[at - columns]) result.add(at - columns);
        if (column + 1 < columns && !walls[at + 1]) result.add(at + 1);
        if (row + 1 < rows && !walls[at + columns]) result.add(at + columns);
        if (column > 0 && !walls[at - 1]) result.add(at - 1);
        return result;
    }
}
