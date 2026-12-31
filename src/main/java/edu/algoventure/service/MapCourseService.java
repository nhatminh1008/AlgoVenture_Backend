package edu.algoventure.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.service.impl.MapExerciseCatalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.MatrixTrace;
import edu.algoventure.domain.game.TreeTraversalTrace;
import edu.algoventure.domain.game.TreeWorkTrace;
import edu.algoventure.dto.response.LessonAttemptScore;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MapCourseService {
    private static final List<String> TREE = List.of(
            "tree-basics", "tree-bfs", "tree-dfs", "bst-search", "bst-insert", "bst-delete");
    private static final List<String> MATRIX = List.of(
            "matrix", "matrix-transpose", "matrix-spiral", "matrix-bfs", "matrix-dfs");

    private static final String LEGACY_PREFIX = """
            SELECT s.lesson_id, s.client_attempt_id, MAX(s.stage) AS stage, SUM(s.valid_moves) AS moves,
                   SUM(s.verified_errors) AS errors, MAX(s.earned_at) AS earned
            FROM game_stage_scores s
            JOIN game_challenges c ON c.id = s.client_attempt_id AND c.user_id = s.user_id AND c.lesson_id = s.lesson_id
            WHERE s.user_id = ? AND s.ranked AND NOT s.terminal AND s.stage IN (1, 2) AND c.assignment_id IS NULL
                AND NOT EXISTS (SELECT 1 FROM completion_records r WHERE r.user_id = s.user_id
                    AND r.lesson_id = s.lesson_id AND r.assignment_id IS NULL AND r.award_recorded)
                AND NOT EXISTS (SELECT 1 FROM game_map_courses r WHERE r.user_id = s.user_id AND r.lesson_id = s.lesson_id)
            GROUP BY s.lesson_id, s.client_attempt_id HAVING COUNT(*) = MAX(s.stage)
            """;

    private final AccountRepository accounts;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;
    private final MapExerciseCatalog mapExercises;
    private final PortalService portal;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    @Value("${app.game.map-tree-resume-enabled:true}")
    private boolean treeEnabled;
    @Value("${app.game.map-matrix-resume-enabled:true}")
    private boolean matrixEnabled;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Issued(String clientAttemptId, int mapStage, int timeLimitSeconds, JsonNode stageTimeLimits,
                         JsonNode rounds, JsonNode boards, Integer treeActionVersion,
                         int previousValidMoves, int previousErrors) {}

    public record Stage(String courseId, int number) {}

    private record Progress(int stage, int moves, int errors) {}

    private record Course(String id, Progress progress, String plan) {}

    public static Stage stageOf(JsonNode issued) {
        if (issued == null || !issued.hasNonNull("mapCourseId")) return null;
        return new Stage(issued.path("mapCourseId").asText(), issued.path("mapStage").asInt());
    }

    public Map<String, Integer> initialStages() {
        var result = new LinkedHashMap<String, Integer>();
        if (treeEnabled) TREE.forEach(id -> result.put(id, 0));
        if (matrixEnabled) MATRIX.forEach(id -> result.put(id, 0));
        return result;
    }

    public Map<String, Integer> stages(String userId) {
        var result = initialStages();
        jdbc.query("""
                SELECT lesson_id, cleared_stage FROM game_map_courses WHERE user_id = ? AND cleared_stage < 3
                """, (row, index) -> Map.entry(row.getString(1), row.getInt(2)), userId)
                .forEach(row -> result.put(row.getKey(), row.getValue()));
        if (treeEnabled || matrixEnabled)
            jdbc.query("SELECT lesson_id, MAX(stage) FROM (" + LEGACY_PREFIX + ") AS prefix GROUP BY lesson_id",
                    (row, index) -> Map.entry(row.getString(1), row.getInt(2)), userId)
                    .forEach(row -> result.replace(row.getKey(), row.getValue()));
        return result;
    }

    public boolean supportsRecommendations(String lessonId) {
        return TREE.contains(lessonId) ? treeEnabled : MATRIX.contains(lessonId) && matrixEnabled;
    }

    @Transactional
    public Issued issue(String userId, String lessonId, Integer requestedStage, String exerciseId) {
        if (!LessonConfiguration.hasCourseStageTimeLimits(lessonId)) throw new ResourceNotFoundException();
        if (requestedStage != null && (requestedStage < 1 || requestedStage > 3))
            throw ApplicationException.validationFailed("Mức độ khó không hợp lệ.");
        accounts.lockById(userId).orElseThrow(ResourceNotFoundException::new);
        var algorithm = algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED)
                .orElseThrow(ResourceNotFoundException::new);
        var limits = LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class));
        JsonNode selected = null;
        if (exerciseId != null) {
            if (requestedStage == null || !supportsRecommendations(lessonId)) throw new ResourceNotFoundException();
            selected = mapExercises.require(userId, lessonId, requestedStage - 1, null, exerciseId, limits);
        }
        // A completed learner may replay any stage, including a legacy completion predating courses.
        boolean completedReplay = requestedStage != null && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM completion_records
                    WHERE user_id = ? AND lesson_id = ? AND assignment_id IS NULL AND award_recorded)
                """, Boolean.class, userId, lessonId));
        var matching = jdbc.query("""
                SELECT id, cleared_stage, valid_moves, verified_errors, plan_json FROM game_map_courses
                WHERE user_id = ? AND lesson_id = ? AND (cleared_stage = 3) = ?
                ORDER BY id LIMIT 1
                """, (row, index) -> new Course(row.getString(1),
                new Progress(row.getInt(2), row.getInt(3), row.getInt(4)), row.getString(5)), userId, lessonId, completedReplay);
        Course course;
        if (matching.isEmpty()) {
            if (!(TREE.contains(lessonId) ? treeEnabled : matrixEnabled)) throw new ResourceNotFoundException();
            var progress = completedReplay ? new Progress(3, 0, 0) : legacyProgress(userId, lessonId);
            var plan = plan(lessonId, limits);
            course = new Course(portal.id(), progress, portal.encode(plan));
            jdbc.update("""
                    INSERT INTO game_map_courses(id, user_id, lesson_id, cleared_stage, valid_moves, verified_errors, plan_json)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, course.id(), userId, lessonId, progress.stage(), progress.moves(), progress.errors(), course.plan());
        } else course = matching.getFirst();

        int nextStage = course.progress().stage() + 1;
        int stage = requestedStage == null ? nextStage : requestedStage;
        if (stage > nextStage)
            throw ApplicationException.validationFailed("Hãy hoàn thành chặng trước của bài học.");
        var input = (ObjectNode) portal.decode(course.plan(), JsonNode.class);
        input.put("mapCourseId", course.id());
        input.put("mapStage", stage);
        boolean matrix = MatrixTrace.supports(lessonId);
        if (!matrix) input.put("roundIndex", stage - 1);
        if (selected != null) {
            ((ArrayNode) input.get(matrix ? "boards" : "rounds")).set(stage - 1, selected);
            if (TreeTraversalTrace.supports(lessonId))
                ((ArrayNode) input.get("sizes")).set(stage - 1, json.getNodeFactory().numberNode(selected.path("nodes").size()));
        }
        int limit = input.path("stageTimeLimits").get(stage - 1).intValue();
        String attempt = portal.id();
        challenges.saveAndFlush(new GameChallenge(attempt, userId, lessonId, null, matrix ? "easy" : "hard",
                portal.encode(input), limit, exerciseId));
        return new Issued(attempt, stage, limit, input.get("stageTimeLimits"), input.get("rounds"), input.get("boards"),
                input.hasNonNull("treeActionVersion") ? input.get("treeActionVersion").intValue() : null,
                course.progress().moves(), course.progress().errors());
    }

    private ObjectNode plan(String lessonId, LessonConfiguration limits) {
        ObjectNode plan;
        if (TreeTraversalTrace.supports(lessonId)) {
            plan = json.valueToTree(TreeTraversalTrace.issue("tree-bfs".equals(lessonId), true, true));
            plan.put("treeActionVersion", TreeTraversalTrace.ACTION_VERSION);
        } else {
            plan = json.createObjectNode();
            if (MatrixTrace.supports(lessonId)) plan.set("boards", json.valueToTree(MatrixTrace.issue(lessonId)));
            else plan.set("rounds", json.valueToTree(TreeWorkTrace.issue(lessonId)));
        }
        plan.set("stageTimeLimits", json.valueToTree(
                List.of(limits.timeLimitFor("easy"), limits.timeLimitFor("medium"), limits.timeLimitFor("hard"))));
        return plan;
    }

    private Progress legacyProgress(String userId, String lessonId) {
        // Import a verified contiguous prefix from a single old map attempt. Terminal scores and classwork
        // are excluded, and a completed lesson or an existing course keeps its established replay behavior.
        var scores = jdbc.query("SELECT stage, moves, errors FROM (" + LEGACY_PREFIX + """
                ) AS prefix WHERE lesson_id = ? ORDER BY stage DESC, earned DESC, client_attempt_id LIMIT 1
                """, (row, index) -> new Progress(row.getInt(1), row.getInt(2), row.getInt(3)), userId, lessonId);
        return scores.isEmpty() ? new Progress(0, 0, 0) : scores.getFirst();
    }

    /** The completion transaction already holds the learner lock. Returns whether this receipt advanced the course. */
    public boolean accept(String userId, String lessonId, Stage stage, LessonAttemptScore score) {
        var saved = jdbc.queryForList("""
                SELECT cleared_stage FROM game_map_courses WHERE id = ? AND user_id = ? AND lesson_id = ?
                """, Integer.class, stage.courseId(), userId, lessonId);
        if (saved.isEmpty() || stage.number() < 1 || stage.number() > 3 || stage.number() > saved.getFirst() + 1)
            throw ApplicationException.validationFailed("Hãy hoàn thành chặng trước của bài học.");
        if (stage.number() <= saved.getFirst()) return false;
        return jdbc.update("""
                UPDATE game_map_courses SET cleared_stage = ?, valid_moves = valid_moves + ?,
                    verified_errors = verified_errors + ?
                WHERE id = ? AND cleared_stage = ?
                """, stage.number(), score.validMoves(), score.verifiedErrors(), stage.courseId(), stage.number() - 1) == 1;
    }
}
