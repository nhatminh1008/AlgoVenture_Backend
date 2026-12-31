package edu.algoventure.service.impl;

import edu.algoventure.domain.game.SortOrder;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.domain.game.CollectionMixedTrace;
import edu.algoventure.domain.game.DijkstraNumberLineTrace;
import edu.algoventure.domain.game.GraphTrace;
import edu.algoventure.domain.game.LinkedStructureTrace;
import edu.algoventure.domain.game.MatrixTrace;
import edu.algoventure.domain.game.SearchTrace;
import edu.algoventure.domain.game.SortTrace;
import edu.algoventure.domain.game.TreeTraversalTrace;
import edu.algoventure.domain.game.TreeWorkTrace;
import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.dto.request.GameplayEventRequest;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.service.MapCourseService;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import static edu.algoventure.service.impl.GameplaySnapshotNormalizer.integers;
import static edu.algoventure.service.impl.GameplaySnapshotNormalizer.placementGoal;

/**
 * Replays reported actions independently of clientOutcome. This never awards lesson completion.
 */
@Service
@RequiredArgsConstructor
public class GameplayObservationEvaluator {
    public static final String ENCODING = "game-state-v1";
    public static final String TARGET = "next_action";
    private final ObjectMapper json;

    public Session start(String lessonId, int stage, JsonNode input, boolean serverInput) {
        return new Session(lessonId, stage, input, serverInput);
    }

    public static String kcId(String lessonId) {
        return lessonId + ".next_action.v1";
    }

    public final class Session {
        private final String lesson;
        private final boolean serverInput;
        private final int stage;
        private JsonNode input;
        private String unavailable;
        private boolean paused;
        private boolean reportedContextSet;
        private final JsonNode matrixBoards;
        private final int singleStage;
        private final boolean classroomRound;
        private final TreeWorkTrace.Round mapTreeRound;
        private int matrixStage;
        private int treeStage = 1;
        private final String treeRounds;
        private final boolean manualTreeActions;
        private final List<List<GameplayActionRequest>> treeActions;
        private final boolean ignoreDuplicateRoads;
        private int treeStageStart;
        private boolean treeCourseValid = true;
        private boolean matrixCourseValid;
        private CollectionMixedTrace.Placement placement;
        private DijkstraNumberLineTrace dijkstra;
        private final List<GameplayActionRequest> accepted = new ArrayList<>();
        private final Set<String> answered = new HashSet<>();
        private final Map<String, Integer> opportunities = new LinkedHashMap<>();

        private Session(String lesson, int stage, JsonNode input, boolean serverInput) {
            this.lesson = lesson;
            this.stage = stage;
            this.serverInput = serverInput;
            treeRounds = TreeWorkTrace.supports(lesson) ? "rounds"
                    : TreeTraversalTrace.supports(lesson) ? "sizes" : null;
            manualTreeActions = serverInput && TreeTraversalTrace.supports(lesson)
                    && TreeTraversalTrace.usesManualActions(input);
            ignoreDuplicateRoads = serverInput && "graph-basics".equals(lesson) && input != null
                    && input.path("roadActionVersion").asInt() == GraphTrace.ROAD_ACTION_VERSION;
            var course = serverInput ? MapCourseService.stageOf(input) : null;
            classroomRound = serverInput && input != null && input.hasNonNull("classroomStage");
            singleStage = classroomRound ? input.path("classroomStage").asInt() : course == null ? 0 : course.number();
            int round = classroomRound ? 0 : Math.max(0, singleStage - 1);
            matrixBoards = serverInput && MatrixTrace.supports(lesson) && input != null ? input.path("boards") : null;
            setInput(matrixBoards == null ? input : matrixBoards.path(round));
            mapTreeRound = singleStage > 0 && TreeWorkTrace.supports(lesson) && this.input != null
                    ? json.convertValue(this.input.path("rounds").path(round), TreeWorkTrace.Round.class) : null;
            if (manualTreeActions && this.input != null && this.input.path("rounds").size() == (classroomRound ? 1 : 3)) {
                var board = json.convertValue(this.input, TreeTraversalTrace.Board.class);
                treeActions = singleStage > 0 ? List.of(TreeTraversalTrace.roundActions(board, singleStage - 1)) :
                        List.of(TreeTraversalTrace.roundActions(board, 0), TreeTraversalTrace.roundActions(board, 1),
                        TreeTraversalTrace.roundActions(board, 2));
            } else treeActions = List.of();
        }

        private void setInput(JsonNode snapshot) {
            try {
                this.input = GameplaySnapshotNormalizer.normalize(json, lesson, stage, snapshot, serverInput);
                unavailable = this.input == null ? "missing_or_invalid_initial_state" : null;
            } catch (RuntimeException ex) {
                input = null;
                unavailable = "missing_or_invalid_initial_state";
            }
            placement = null;
            dijkstra = null;
            if (input != null && input.hasNonNull("dijkstraTraceBack"))
                dijkstra = new DijkstraNumberLineTrace(json.convertValue(input, GraphTrace.Board.class));
            if (input != null && CollectionMixedTrace.supports(lesson)) {
                boolean queue = "queue-mixed".equals(lesson);
                if (input.has("sortOrder"))
                    placement = new CollectionMixedTrace.Placement(queue, SortOrder.values(input), SortOrder.issued(input));
                else if (input.has("goal"))
                    placement = new CollectionMixedTrace.Placement(queue,
                        GameDifficulty.fromValue(input.path("difficulty").asText()), placementGoal(input));
            }
        }

        /**
         * Keep a contradictory raw report, but never grade it as if the learner saw the issued board.
         */
        public void checkReportedInput(JsonNode snapshot) {
            if (!serverInput || snapshot == null) return;
            try {
                JsonNode reported = GameplaySnapshotNormalizer.normalize(json, lesson, stage, snapshot, true);
                if (!Objects.equals(input, reported) && (singleStage > 0 || !sameFullCourse(lesson, input, reported)))
                    unavailable = "reported_state_differs_from_server_challenge";
                else if (!reportedContextSet) {
                    input = reported;
                    reportedContextSet = true;
                }
            } catch (RuntimeException invalid) {
                unavailable = "reported_state_differs_from_server_challenge";
            }
        }

        public Map<String, Object> evaluate(GameplayEventRequest event) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("schemaVersion", 1);
            result.put("lessonId", lesson);
            result.put("sequence", event.getSequence());
            result.put("eventId", event.getEventId());
            result.put("kind", event.getKind());
            result.put("encodingVersion", ENCODING);
            result.put("predictionTarget", TARGET);
            result.put("kcId", kcId(lesson));
            result.put("serverVerified", false);
            result.put("inputVerified", serverInput);
            result.put("inputProvenance", serverInput ? "server_challenge" : input == null ? "unverified_client_snapshot" : "validated_client_snapshot");
            result.put("firstResponse", false);
            if (!"action".equals(event.getKind())) {
                if (singleStage > 0 && Set.of("stage", "stage_completed").contains(event.getKind())) {
                    treeCourseValid = matrixCourseValid = false;
                    return unavailable(result, "stage_transition_requires_new_attempt");
                }
                if ("stage".equals(event.getKind())) {
                    int clearedStage = clearedCourseStage();
                    if (!paused && clearedStage > 0 && clearedStage < 3) result.put("clearedStage", clearedStage);
                    if (treeRounds != null) {
                        JsonNode next = event.getInputSnapshot();
                        treeCourseValid = clearedStage == treeStage && treeStage < 3
                                && next != null && next.path("roundIndex").asInt(-1) == treeStage;
                        treeStage++;
                        treeStageStart = accepted.size();
                    }
                }
                if (MatrixTrace.supports(lesson)) checkMatrixStage(event);
                if (serverInput && matrixBoards == null && Set.of("started", "stage").contains(event.getKind()))
                    checkReportedInput(event.getInputSnapshot());
                if (!serverInput && Set.of("started", "stage").contains(event.getKind()) && event.getInputSnapshot() != null) {
                    JsonNode previous = input;
                    setInput(event.getInputSnapshot());
                    if (sameFullCourse(lesson, previous, input)) input = previous;
                    else if (!Objects.equals(previous, input)) accepted.clear();
                }
                if ("pause".equals(event.getKind())) paused = true;
                if ("resume".equals(event.getKind())) paused = false;
                result.put("reason", "lifecycle_event");
                if (!paused && "stage_completed".equals(event.getKind())) {
                    int clearedStage = clearedCourseStage();
                    if (clearedStage > 0 && clearedStage < 3) result.put("clearedStage", clearedStage);
                }
                if ("completed".equals(event.getKind())) {
                    boolean verified = completionVerified();
                    result.put("completionVerified", verified);
                    boolean matrix = MatrixTrace.supports(lesson);
                    if (matrix && (singleStage == 0 || classroomRound))
                        result.put("matrixCompletionVerified", verified && matrixCourseValid && matrixStage == (classroomRound ? singleStage : 3));
                    if (!paused && verified) {
                        if (singleStage > 0) result.put("clearedStage", singleStage);
                        else if (!matrix && treeRounds == null) result.put("clearedStage", 0);
                        else if (clearedCourseStage() == 3) result.put("clearedStage", 3);
                    }
                }
                return result;
            }
            if (unavailable != null) return unavailable(result, unavailable);
            if (paused) return unavailable(result, "action_while_paused");
            if ((CollectionMixedTrace.supports(lesson)
                    || CollectionTrace.singleOperation(lesson) && input.has("collectionRulesVersion"))
                    && completionVerified())
                return unavailable(result, "collection_already_completed");
            Integer index = integer(event.getIndex(), event.getDetails(), "index");
            Integer target = Set.of("selection", "insertion").contains(lesson) ? null
                    : integer(event.getTarget(), event.getDetails(), "target");
            if (!manualTreeActions && !MatrixTrace.supports(lesson) && dijkstra == null
                    && ("undone".equals(event.getClientOutcome()) || "undo".equals(event.getAction()))) {
                int removed = -1;
                for (int i = CollectionMixedTrace.supports(lesson) ? -1 : accepted.size() - 1; i >= 0; i--) {
                    var previous = accepted.get(i);
                    if (!"round".equals(previous.action()) && ("undo".equals(event.getAction())
                            || Objects.equals(previous.action(), event.getAction()) && Objects.equals(previous.index(), index))) {
                        removed = i;
                        break;
                    }
                    if (!Set.of("quick", "merge", "graph-basics").contains(lesson)) break;
                }
                var remaining = new ArrayList<>(accepted);
                if (removed >= 0) remaining.remove(removed);
                boolean matches = removed >= 0 && validPrefix(lesson, stage, input, remaining);
                if (matches) {
                    accepted.clear();
                    accepted.addAll(remaining);
                }
                result.put("stateChanged", matches);
                return unavailable(result, matches ? "undo_control" : "undo_without_matching_action");
            }
            if (Set.of("hint", "inspect", "reveal", "settings", "reset", "restart").contains(Objects.toString(event.getAction(), "")))
                return unavailable(result, "non_decision_action");
            if (index == null || event.getAction() == null) return unavailable(result, "missing_action_coordinates");
            if (CollectionTrace.supports(lesson) && lesson.endsWith("peek") && "peek".equals(event.getAction())
                    && !accepted.isEmpty() && "peek".equals(accepted.getLast().action()) && Objects.equals(accepted.getLast().index(), index))
                return unavailable(result, "repeated_read_control");

            var action = new GameplayActionRequest(event.getAction(), index, target);
            if (ignoreDuplicateRoads && "build".equals(action.action())
                    && accepted.contains(action))
                return unavailable(result, "non_decision_action");
            if (manualTreeActions && (!treeCourseValid || treeStage > treeActions.size()))
                return unavailable(result, "invalid_tree_stage");
            int traversalRound = input.path("roundIndex").asInt() + treeStage;
            var traversalPlan = TreeTraversalTrace.supports(lesson) ? input.path("rounds").path(classroomRound ? 0 : traversalRound - 1) : null;
            String traversalOrder = traversalPlan == null ? null : traversalPlan.path("order").asText(null);
            var state = input;
            int prefixLength = accepted.size();
            boolean correct;
            if (placement != null) {
                ObjectNode positionState = input.deepCopy();
                positionState.set("cards", json.valueToTree(placement.cards()));
                state = positionState;
                prefixLength = placement.moves();
                correct = placement.apply(action);
            } else if (dijkstra != null) {
                correct = dijkstra.apply(action);
                // Keep valid_moves comparable with attempts that report only settled vertices.
                if (!"settle".equals(action.action())) result.put("countsAsMove", false);
            } else if (manualTreeActions) {
                var expected = treeActions.get(treeStage - 1);
                int decision = accepted.size() - treeStageStart;
                correct = decision < expected.size() && expected.get(decision).equals(action);
            } else {
                var next = new ArrayList<>(accepted);
                next.add(action);
                if (mapTreeRound != null)
                    correct = TreeWorkTrace.validateRoundPrefix(lesson, singleStage - 1, mapTreeRound, next);
                else correct = (traversalOrder == null || Objects.equals(target, traversalRound - 1))
                        && validPrefix(lesson, stage, input, next) && validGesture(lesson, input, accepted, event);
            }
            if ("round".equals(action.action())) {
                if (correct) accepted.add(action);
                result.put("stateChanged", correct);
                return unavailable(result, correct ? "round_control" : "invalid_round_control");
            }
            if ("tree-basics".equals(lesson) && "remove".equals(action.action())) {
                if (correct) accepted.add(action);
                result.put("stateChanged", correct);
                return unavailable(result, correct ? "remove_control" : "invalid_remove_control");
            }
            String question = questionId(lesson, stage, state, accepted);
            int opportunity = opportunities.computeIfAbsent(question, ignored -> opportunities.size() + 1);
            result.put("questionId", question);
            result.put("stage", stage);
            if (traversalOrder != null) {
                result.put("treeTraversal", Map.of("stage", traversalRound, "order", traversalOrder,
                        "nodeCount", traversalPlan.path("nodes").size()));
            }
            result.put("inputSnapshot", state.deepCopy());
            result.put("acceptedActions", List.copyOf(accepted));
            result.put("serverVerified", true);
            result.put("correct", correct);
            result.put("firstResponse", answered.add(question));
            result.put("opportunity", opportunity);
            result.put("reason", "server_replayed_action");
            result.put("acceptedPrefixLength", prefixLength);
            if (event.getClientOutcome() != null)
                result.put("clientOutcomeMatches", correct == "accepted".equals(event.getClientOutcome()));
            if (correct && placement == null) accepted.add(action);
            return result;
        }

        private int clearedCourseStage() {
            if (MatrixTrace.supports(lesson))
                return matrixCourseValid && completionVerified() ? matrixStage : 0;
            if (treeRounds == null || !treeCourseValid || unavailable != null || input == null
                    || input.path(treeRounds).size() != 3 || input.path("roundIndex").asInt() != 0) return 0;
            if (manualTreeActions)
                return treeStage <= treeActions.size() && accepted.size() - treeStageStart == treeActions.get(treeStage - 1).size()
                        ? treeStage : 0;
            if (TreeTraversalTrace.supports(lesson)) {
                int required = 0;
                for (int i = 0; i < treeStage; i++) required += input.path("sizes").get(i).intValue();
                return accepted.size() == required ? treeStage : 0;
            }
            ObjectNode throughStage = input.deepCopy();
            var rounds = throughStage.putArray(treeRounds);
            for (int i = 0; i < treeStage; i++) rounds.add(input.path(treeRounds).get(i));
            return complete(lesson, stage, throughStage, accepted) ? treeStage : 0;
        }

        boolean hasUnfinishedIssuedStage() {
            if (!serverInput || paused || unavailable != null || input == null || !treeCourseValid
                    || matrixBoards != null && !matrixCourseValid) return false;
            return !completionVerified() && clearedCourseStage() == 0;
        }

        private boolean completionVerified() {
            if (dijkstra != null) return unavailable == null && dijkstra.finished();
            if (singleStage > 0) {
                if (unavailable != null || input == null || !treeCourseValid) return false;
                if (matrixBoards != null) return matrixCourseValid && MatrixTrace.verifies(lesson, input, accepted);
                if (manualTreeActions)
                    return treeActions.size() == 1 && accepted.size() == treeActions.getFirst().size();
                if (classroomRound && TreeTraversalTrace.supports(lesson)) return treeTraversalPrefix(input, accepted, true);
                return mapTreeRound != null && TreeWorkTrace.verifiesRound(lesson, singleStage - 1, mapTreeRound, accepted);
            }
            if (manualTreeActions) return clearedCourseStage() == 3;
            return unavailable == null && input != null
                    && (placement == null ? complete(lesson, stage, input, accepted) : placement.finished());
        }

        private void checkMatrixStage(GameplayEventRequest event) {
            if ("started".equals(event.getKind())) {
                matrixStage = singleStage > 0 ? singleStage : 1;
                matrixCourseValid = stage == matrixStage && event.getSequence() == 1 && unavailable == null
                        && (matrixBoards == null || matrixBoards.isArray() && matrixBoards.size() == (classroomRound ? 1 : 3))
                        && MatrixTrace.matchesCourseStage(lesson, input, matrixStage)
                        && (event.getInputSnapshot() == null || Objects.equals(input,
                                GameplaySnapshotNormalizer.normalize(json, lesson, stage,
                                        event.getInputSnapshot(), serverInput)));
            } else if ("stage".equals(event.getKind())) {
                matrixCourseValid = matrixCourseValid && completionVerified()
                        && MatrixTrace.matchesCourseStage(lesson, event.getInputSnapshot(), matrixStage + 1);
                matrixStage++;
                if (matrixBoards != null) {
                    accepted.clear();
                    setInput(matrixBoards.path(matrixStage - 1));
                    checkReportedInput(event.getInputSnapshot());
                    matrixCourseValid = matrixCourseValid && unavailable == null;
                }
            }
        }

        private Map<String, Object> unavailable(Map<String, Object> result, String reason) {
            result.put("reason", reason);
            return result;
        }
    }

    private Integer integer(Integer explicit, Map<String, JsonNode> details, String name) {
        if (explicit != null) return explicit;
        JsonNode value = details == null ? null : details.get(name);
        return value != null && value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
    }

    private boolean validGesture(String lesson, JsonNode input, List<GameplayActionRequest> prefix, GameplayEventRequest event) {
        if ("dfs".equals(lesson) && input.path("dfsStackVersion").asInt() == GraphTrace.DFS_STACK_VERSION
                && event.getDetails() != null && event.getDetails().get("gesture") instanceof TextNode gesture
                && "non_top_card".equals(gesture.asText()))
            return false;
        Integer drop = integer(event.getTarget(), event.getDetails(), "target");
        if (drop != null && "selection".equals(lesson)) return drop == selectionDrop(directionalValues(input), prefix);
        if (drop != null && "insertion".equals(lesson))
            return drop == insertionDrop(directionalValues(input), prefix.size());
        Integer slot = integer(null, event.getDetails(), "slot");
        if ("merge".equals(lesson) && slot != null) return event.getIndex() != null && event.getTarget() != null
                && SortTrace.validateMergeSlot(integers(input.path("input"), 2, 32), prefix, event.getAction(), event.getIndex(), event.getTarget(), slot, SortOrder.issued(input));
        Integer concept = integer(null, event.getDetails(), "concept");
        if ("linked-list".equals(lesson) && "label".equals(event.getAction()) && concept != null)
            return Objects.equals(event.getIndex(), concept);
        return true;
    }

    private JsonNode directionalValues(JsonNode input) {
        return json.valueToTree(SortOrder.normalize(integers(input.path("input"), 2, 32), SortOrder.issued(input)));
    }

    private int selectionDrop(JsonNode values, List<GameplayActionRequest> prefix) {
        var cards = new ArrayList<Integer>();
        for (int i = 0; i < values.size(); i++) cards.add(i);
        int consumed = 0;
        for (int first = 0; first < cards.size() - 1; first++) {
            int minimum = Integer.MAX_VALUE;
            for (int i = first; i < cards.size(); i++) minimum = Math.min(minimum, values.get(cards.get(i)).asInt());
            if (values.get(cards.get(first)).asInt() == minimum) continue;
            if (consumed == prefix.size()) return first;
            Collections.swap(cards, first, cards.indexOf(prefix.get(consumed++).index()));
        }
        return -1;
    }

    private int insertionDrop(JsonNode values, int consumed) {
        var cards = new ArrayList<Integer>();
        for (int i = 0; i < values.size(); i++) cards.add(i);
        int step = 0;
        for (int cursor = 1; cursor < cards.size(); cursor++) {
            int key = cards.get(cursor);
            if (values.get(cards.get(cursor - 1)).asInt() <= values.get(key).asInt()) continue;
            if (step++ == consumed) return -1;
            int hole = cursor;
            while (hole > 0 && values.get(cards.get(hole - 1)).asInt() > values.get(key).asInt()) {
                if (step++ == consumed) return hole;
                cards.set(hole, cards.get(hole - 1));
                hole--;
            }
            if (step++ == consumed) return hole;
            cards.set(hole, key);
        }
        return -2;
    }

    /**
     * The current answer, timestamps, identity, and future actions are deliberately absent.
     */
    public String questionId(String lesson, int stage, JsonNode input, List<GameplayActionRequest> prefix) {
        var context = json.createObjectNode();
        context.put("lessonId", lesson);
        context.put("stage", stage);
        if (CollectionMixedTrace.supports(lesson) && !input.has("goal") && !input.has("sortOrder")) {
            // Group equivalent decisions across shuffled decks. Parity becomes visible after Peek.
            int step = prefix.size();
            String difficulty = input.path("difficulty").asText();
            context.put("collectionRulesVersion", 1);
            context.put("difficulty", difficulty);
            context.put("step", step);
            int phase = step % CollectionMixedTrace.HARD_ROUND_STEPS;
            if ("hard".equals(difficulty) && (phase == 1 || phase == 2)) {
                int inspected = prefix.get(step - phase).index();
                context.put("inspectedEven", CollectionMixedTrace.isEven(input.path("input").get(inspected).asInt()));
            }
        } else if (CollectionTrace.singleOperation(lesson) && input.has("collectionRulesVersion")) {
            context.put("collectionRulesVersion", input.get("collectionRulesVersion").intValue());
            context.put("inputSize", input.path("input").size());
            context.put("step", prefix.size());
        } else {
            context.set("inputSnapshot", input);
            context.set("acceptedActions", json.valueToTree(prefix));
        }
        try {
            String canonical = json.writeValueAsString(canonical(context));
            return ENCODING + ":" + HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot encode observation state", ex);
        }
    }

    private JsonNode canonical(JsonNode value) {
        if (value.isObject()) {
            ObjectNode result = json.createObjectNode();
            var names = new ArrayList<String>();
            value.fieldNames().forEachRemaining(names::add);
            Collections.sort(names);
            names.forEach(name -> result.set(name, canonical(value.get(name))));
            return result;
        }
        if (value.isArray()) {
            ArrayNode result = json.createArrayNode();
            value.forEach(item -> result.add(canonical(item)));
            return result;
        }
        return value;
    }

    private boolean sameFullCourse(String lesson, JsonNode first, JsonNode second) {
        if (first == null || second == null || !first.isObject() || !second.isObject()) return false;
        String field = TreeWorkTrace.supports(lesson) ? "rounds" : TreeTraversalTrace.supports(lesson) ? "sizes" : null;
        if (field == null || first.path(field).size() != 3 || second.path(field).size() != 3) return false;
        ObjectNode a = first.deepCopy(), b = second.deepCopy();
        a.remove("roundIndex");
        b.remove("roundIndex");
        return a.equals(b);
    }

    private boolean validPrefix(String lesson, int stage, JsonNode input, List<GameplayActionRequest> actions) {
        return matchesTrace(lesson, stage, input, actions, false);
    }

    private boolean complete(String lesson, int stage, JsonNode input, List<GameplayActionRequest> actions) {
        return matchesTrace(lesson, stage, input, actions, true);
    }

    private boolean matchesTrace(String lesson, int stage, JsonNode input, List<GameplayActionRequest> actions,
                                 boolean requireComplete) {
        try {
            if (!requireComplete && actions.stream().anyMatch(action -> action.index() == null || action.index() < 0
                    || action.index() > 126 || action.target() != null && (action.target() < 0 || action.target() > 126)))
                return false;
            if (SortTrace.supports(lesson)) {
                var values = integers(input.path("input"), 2, 32);
                var order = SortOrder.issued(input);
                return requireComplete ? SortTrace.verifies(lesson, values, actions, order)
                        : SortTrace.validatePrefix(lesson, values, actions, order);
            }
            boolean linear = "linear".equals(lesson);
            if (linear || "binary".equals(lesson)) {
                var values = integers(input.path("values"), 1, 64);
                int target = input.path("target").asInt();
                if (linear) return requireComplete ? SearchTrace.verifiesLinear(values, target, actions)
                        : SearchTrace.validateLinearPrefix(values, target, actions);
                return requireComplete ? SearchTrace.verifiesBinary(values, target, actions)
                        : SearchTrace.validateBinaryPrefix(values, target, actions);
            }
            if (CollectionMixedTrace.supports(lesson)) {
                var solution = collectionSolution(lesson, input);
                if (requireComplete) return solution.equals(actions);
                return actions.size() <= solution.size() && solution.subList(0, actions.size()).equals(actions);
            }
            if (CollectionTrace.singleOperation(lesson)) {
                int size = input.path("input").size();
                int version = input.path("collectionRulesVersion").asInt();
                return requireComplete ? CollectionTrace.verifies(lesson, size, actions, version)
                        : CollectionTrace.validatePrefix(lesson, size, actions, version);
            }
            if (GraphTrace.supports(lesson)) {
                var board = json.convertValue(input, GraphTrace.Board.class);
                return requireComplete ? GraphTrace.verifies(lesson, board, actions)
                        : GraphTrace.validatePrefix(lesson, board, actions);
            }
            if ("linked-reversal".equals(lesson))
                return LinkedStructureTrace.reversalTelemetry(linkedDeck(lesson, stage, input).values(), actions, requireComplete);
            if (LinkedStructureTrace.supports(lesson)) {
                var deck = linkedDeck(lesson, stage, input);
                return requireComplete ? LinkedStructureTrace.verifies(lesson, stage, deck, actions)
                        : LinkedStructureTrace.validatePrefix(lesson, stage, deck, actions);
            }
            if ("linked-traversal".equals(lesson) || "linked-search".equals(lesson))
                return linkedPrefix(input, actions, requireComplete);
            if (TreeTraversalTrace.supports(lesson))
                return treeTraversalPrefix(input, actions, requireComplete);
            if (TreeWorkTrace.supports(lesson)) return treeWorkPrefix(lesson, input, actions, requireComplete);
            if (lesson.startsWith("matrix"))
                return requireComplete ? MatrixTrace.verifies(lesson, input, actions)
                        : MatrixTrace.validatePrefix(lesson, input, actions);
            return false;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private List<GameplayActionRequest> collectionSolution(String lesson, JsonNode input) {
        return CollectionMixedTrace.solution(lesson, GameDifficulty.fromValue(input.path("difficulty").asText()),
                integers(input.path("input"), 4, 8));
    }

    private LinkedStructureTrace.Deck linkedDeck(String lesson, int stage, JsonNode input) {
        return input.has("values") ? new LinkedStructureTrace.Deck(integers(input.path("values"), 1, 6),
                integers(input.path("supply"), 0, 3)) : LinkedStructureTrace.preset(lesson, stage);
    }

    private boolean linkedPrefix(JsonNode input, List<GameplayActionRequest> actions, boolean requireComplete) {
        List<Integer> values = integers(input.path("values"), 1, 64);
        boolean search = input.has("target");
        int endpoint = search ? values.indexOf(input.path("target").asInt()) : values.size() - 1;
        int required = endpoint + 1 + (search ? 1 : 0);
        if (actions.size() > required || requireComplete && actions.size() != required) return false;
        for (int i = 0; i < actions.size(); i++) {
            var action = actions.get(i);
            boolean claim = search && i == endpoint + 1;
            if (!Objects.equals(action.action(), claim ? "claim" : "visit")
                    || action.index() != (claim ? endpoint : i) || action.target() != null) return false;
        }
        return true;
    }

    private boolean treeWorkPrefix(String lesson, JsonNode input, List<GameplayActionRequest> actions, boolean complete) {
        var rounds = json.convertValue(input.path("rounds"), new TypeReference<List<TreeWorkTrace.Round>>() {
        });
        int offset = input.path("roundIndex").asInt(0), current = 0;
        if (rounds.size() == 3) rounds = rounds.subList(offset, rounds.size());
        var segment = new ArrayList<GameplayActionRequest>();
        for (var action : actions) {
            if ("round".equals(action.action()) && !segment.isEmpty()) {
                if (!TreeWorkTrace.verifiesRound(lesson, offset + current, rounds.get(current), segment)) return false;
                current++;
                segment.clear();
            }
            if (current >= rounds.size() || "round".equals(action.action()) && action.index() != offset + current)
                return false;
            segment.add(action);
        }
        return complete ? current == rounds.size() - 1
                && TreeWorkTrace.verifiesRound(lesson, offset + current, rounds.get(current), segment)
                : TreeWorkTrace.validateRoundPrefix(lesson, offset + current, rounds.get(current), segment);
    }

    private boolean treeTraversalPrefix(JsonNode input, List<GameplayActionRequest> actions, boolean requireComplete) {
        var board = json.convertValue(input, TreeTraversalTrace.Board.class);
        return TreeTraversalTrace.matches(board, actions, input.path("roundIndex").asInt(), requireComplete);
    }
}
