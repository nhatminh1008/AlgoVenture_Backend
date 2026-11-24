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
        private final int mapStage;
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
            mapStage = course == null ? 0 : course.number();
            matrixBoards = serverInput && MatrixTrace.supports(lesson) && input != null ? input.path("boards") : null;
            setInput(matrixBoards == null ? input : matrixBoards.path(mapStage > 0 ? mapStage - 1 : 0));
            mapTreeRound = mapStage > 0 && TreeWorkTrace.supports(lesson) && this.input != null
                    ? json.convertValue(this.input.path("rounds").path(mapStage - 1), TreeWorkTrace.Round.class) : null;
            if (manualTreeActions && this.input != null && this.input.path("rounds").size() == 3) {
                var board = json.convertValue(this.input, TreeTraversalTrace.Board.class);
                treeActions = mapStage > 0 ? List.of(TreeTraversalTrace.roundActions(board, mapStage - 1)) :
                        List.of(TreeTraversalTrace.roundActions(board, 0), TreeTraversalTrace.roundActions(board, 1),
                        TreeTraversalTrace.roundActions(board, 2));
            } else treeActions = List.of();
        }

        private void setInput(JsonNode snapshot) {
            try {
                this.input = normalizedInput(lesson, stage, snapshot, serverInput);
                unavailable = this.input == null ? "missing_or_invalid_initial_state" : null;
            } catch (RuntimeException ex) {
                input = null;
                unavailable = "missing_or_invalid_initial_state";
            }
            placement = null;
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
                JsonNode reported = normalizedInput(lesson, stage, snapshot, true);
                if (!Objects.equals(input, reported) && (mapStage > 0 || !sameFullCourse(lesson, input, reported)))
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
                if (mapStage > 0 && Set.of("stage", "stage_completed").contains(event.getKind())) {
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
                    if (matrix && mapStage == 0) result.put("matrixCompletionVerified", verified && matrixCourseValid && matrixStage == 3);
                    if (!paused && verified) {
                        if (mapStage > 0) result.put("clearedStage", mapStage);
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
            if (!manualTreeActions && !MatrixTrace.supports(lesson)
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
            var traversalPlan = TreeTraversalTrace.supports(lesson) ? input.path("rounds").path(traversalRound - 1) : null;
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
            } else if (manualTreeActions) {
                var expected = treeActions.get(treeStage - 1);
                int decision = accepted.size() - treeStageStart;
                correct = decision < expected.size() && expected.get(decision).equals(action);
            } else {
                var next = new ArrayList<>(accepted);
                next.add(action);
                if (mapTreeRound != null)
                    correct = TreeWorkTrace.validateRoundPrefix(lesson, mapStage - 1, mapTreeRound, next);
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
            if (mapStage > 0) {
                if (unavailable != null || input == null || !treeCourseValid) return false;
                if (matrixBoards != null) return matrixCourseValid && MatrixTrace.verifies(lesson, input, accepted);
                if (manualTreeActions)
                    return treeActions.size() == 1 && accepted.size() == treeActions.getFirst().size();
                return mapTreeRound != null && TreeWorkTrace.verifiesRound(lesson, mapStage - 1, mapTreeRound, accepted);
            }
            if (manualTreeActions) return clearedCourseStage() == 3;
            return unavailable == null && input != null
                    && (placement == null ? complete(lesson, stage, input, accepted) : placement.finished());
        }

        private void checkMatrixStage(GameplayEventRequest event) {
            if ("started".equals(event.getKind())) {
                matrixStage = mapStage > 0 ? mapStage : 1;
                matrixCourseValid = stage == matrixStage && event.getSequence() == 1 && unavailable == null
                        && (matrixBoards == null || matrixBoards.isArray() && matrixBoards.size() == 3)
                        && MatrixTrace.matchesCourseStage(lesson, input, matrixStage)
                        && (event.getInputSnapshot() == null || Objects.equals(input,
                                normalizedInput(lesson, stage, event.getInputSnapshot(), serverInput)));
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

    private JsonNode normalizedInput(String lesson, int stage, JsonNode value, boolean serverInput) {
        if (value == null || value.isNull() || stage < 1 || stage > 3) return null;
        ObjectNode normalized = json.createObjectNode();
        if (SortTrace.supports(lesson)) {
            List<Integer> values = integers(value.path("input"), 2, 32);
            if (values == null) return null;
            normalized.set("input", json.valueToTree(values));
            String order = SortOrder.issued(value);
            if (!Set.of("ascending", "descending").contains(order)) return null;
            if ("descending".equals(order)) normalized.put("sortOrder", order);
        } else if ("linear".equals(lesson) || "binary".equals(lesson)) {
            List<Integer> values = integers(value.path("values"), 1, 64);
            JsonNode target = value.path("target");
            if (values == null || !target.isIntegralNumber() || !target.canConvertToInt() || !values.contains(target.intValue()))
                return null;
            if ("binary".equals(lesson))
                for (int i = 1; i < values.size(); i++) if (values.get(i - 1) > values.get(i)) return null;
            normalized.set("values", json.valueToTree(values));
            normalized.put("target", target.intValue());
        } else if (CollectionTrace.supports(lesson)) {
            List<Integer> values = integers(value.isArray() ? value : value.path("input"), 1, 64);
            if (values == null) return null;
            if (CollectionMixedTrace.supports(lesson)) {
                if (stage != 1 || !value.path("difficulty").isTextual()) return null;
                var difficulty = GameDifficulty.fromValue(value.path("difficulty").asText());
                if (!CollectionMixedTrace.validInput(values, difficulty)) return null;
                normalized.put("difficulty", difficulty.value());
                if (value.hasNonNull("sortOrder")) {
                    String order = value.path("sortOrder").asText();
                    if (value.hasNonNull("goal") || !Set.of("ascending", "descending").contains(order)
                            || CollectionMixedTrace.inOrder("queue-mixed".equals(lesson), values, order)) return null;
                    normalized.put("sortOrder", order);
                } else if (value.hasNonNull("goal")) {
                    var goal = placementGoal(value);
                    if (!CollectionMixedTrace.validGoal("queue-mixed".equals(lesson), difficulty, goal)) return null;
                    normalized.set("goal", json.valueToTree(goal));
                }
            }
            if (CollectionTrace.singleOperation(lesson) && value.hasNonNull("collectionRulesVersion")) {
                int version = value.get("collectionRulesVersion").asInt(-1);
                if (version != CollectionTrace.SINGLE_PEEK_VERSION && version != CollectionTrace.DRAIN_PEEK_VERSION) return null;
                normalized.put("collectionRulesVersion", version);
            }
            normalized.set("input", json.valueToTree(values));
        } else if (GraphTrace.supports(lesson)) {
            var board = json.convertValue(value, GraphTrace.Board.class);
            if (!GraphTrace.validBoard(lesson, board)) return null;
            var edges = board.edges().stream().sorted(Comparator.comparingInt(GraphTrace.Edge::from).thenComparingInt(GraphTrace.Edge::to)).toList();
            if (!serverInput && java.util.stream.IntStream.range(0, 3).noneMatch(level -> {
                var preset = GraphTrace.board(lesson, level);
                return board.budget() == preset.budget() && edges.size() == preset.edges().size()
                        && edges.containsAll(preset.edges());
            })) return null;
            return json.valueToTree(new GraphTrace.Board(edges, board.budget(), board.manualDiscovery(), null, board.dfsStackVersion()));
        } else if (LinkedStructureTrace.supports(lesson)) {
            if (value.has("stage") && value.path("stage").asInt(-1) != stage) return null;
            var preset = LinkedStructureTrace.preset(lesson, stage);
            List<Integer> values = !value.has("values") || value.path("values").isArray() && value.path("values").isEmpty()
                    ? preset.values() : integers(value.path("values"), 1, 6);
            List<Integer> supply = value.hasNonNull("supply") ? integers(value.path("supply"), 0, 3) : preset.supply();
            var deck = new LinkedStructureTrace.Deck(values, supply);
            if (!LinkedStructureTrace.validDeck(lesson, stage, deck) || !serverInput && !preset.equals(deck)) return null;
            if (value.has("head") && value.path("head").asInt(-1) != values.getFirst()) return null;
            if (value.has("links")) {
                var links = value.path("links");
                if (!links.isObject() || links.size() != values.size()) return null;
                for (int i = 0; i < values.size(); i++) {
                    JsonNode next = links.get(values.get(i).toString());
                    int expected = i == values.size() - 1 ? 0 : values.get(i + 1);
                    if (next == null || !(next.isNull() && expected == 0)
                            && (!next.isIntegralNumber() || next.asInt() != expected)) return null;
                }
            }
            if (value.has("removalTargets")) {
                var expected = "linked-deletion".equals(lesson) ? values.subList(0, stage) : List.<Integer>of();
                if (!expected.equals(integers(value.path("removalTargets"), 0, 3))) return null;
            }
            normalized.put("stage", stage);
            if (!preset.equals(deck)) {
                normalized.set("values", json.valueToTree(values));
                normalized.set("supply", json.valueToTree(supply));
            }
        } else if ("linked-traversal".equals(lesson) || "linked-search".equals(lesson)) {
            if (stage < 1 || stage > 3 || value.has("stage") && value.path("stage").asInt(-1) != stage) return null;
            List<Integer> values = integers(value.path("values"), stage + 4, stage + 4);
            if (values == null || new HashSet<>(values).size() != values.size()
                    || values.stream().anyMatch(number -> number < 1 || number > 99)) return null;
            if ("linked-search".equals(lesson)) {
                JsonNode target = value.path("target");
                if (!target.isIntegralNumber() || !target.canConvertToInt() || !values.contains(target.intValue()))
                    return null;
                normalized.put("target", target.intValue());
            } else if (!serverInput && !List.of(8, 3, 6, 1, 2, 5, 9).subList(0, stage + 4).equals(values)) return null;
            normalized.put("stage", stage);
            normalized.set("values", json.valueToTree(values));
        } else if (TreeTraversalTrace.supports(lesson)) {
            boolean breadth = "tree-bfs".equals(lesson);
            List<Integer> sizes = integers(value.path("sizes"), 1, 3);
            int offset = value.path("roundIndex").asInt(0);
            boolean flexible = breadth && value.path("flexibleWithinLevel").asBoolean(false);
            if (sizes == null || offset < 0 || offset > 2 || sizes.size() < 3 && offset + sizes.size() > 3
                    || value.path("breadthFirst").asBoolean(!breadth) != breadth) return null;

            var rounds = value.path("rounds");
            boolean hasRounds = !rounds.isMissingNode() && !rounds.isNull();
            if (hasRounds && (!rounds.isArray() || rounds.size() != 3 || sizes.size() != 3)) return null;
            boolean randomRules = hasRounds && rounds.get(0).hasNonNull("order");
            if (randomRules && flexible) return null;
            for (int i = 0; i < sizes.size(); i++) {
                int size = sizes.get(i);
                if (randomRules ? !TreeTraversalTrace.validSize(size, i)
                        : size != TreeTraversalTrace.legacySize(breadth, sizes.size() == 3 ? i : offset + i)) return null;
            }

            normalized.put("breadthFirst", breadth);
            normalized.put("flexibleWithinLevel", flexible);
            normalized.put("roundIndex", offset);
            normalized.set("sizes", json.valueToTree(sizes));
            if (hasRounds) {
                var issuedRounds = normalized.putArray("rounds");
                for (int i = 0; i < rounds.size(); i++) {
                    var plan = rounds.get(i);
                    var nodes = plan.path("nodes");
                    if (!validTraversalNodes(nodes, sizes.get(i), randomRules)) return null;
                    var verified = issuedRounds.addObject();
                    verified.set("nodes", nodes);
                    if (randomRules) {
                        var order = plan.path("order");
                        if (!order.isTextual() || !TreeTraversalTrace.validOrder(breadth, order.textValue())) return null;
                        verified.put("order", order.textValue());
                    } else if (plan.hasNonNull("order")) return null;
                }
                if (value.hasNonNull("nodes") && !value.get("nodes").equals(rounds.get(offset).path("nodes"))) return null;
            }
        } else if (TreeWorkTrace.supports(lesson)) {
            if (!value.path("rounds").isArray() || value.path("rounds").isEmpty() || value.path("rounds").size() > 3)
                return null;
            var rounds = json.convertValue(value.path("rounds"), new TypeReference<List<TreeWorkTrace.Round>>() {
            });
            int offset = value.path("roundIndex").asInt(0);
            if (offset < 0 || offset > 2 || rounds.size() < 3 && offset + rounds.size() > 3) return null;
            for (var round : rounds) if (!validTreeRound(lesson, round)) return null;
            normalized.put("roundIndex", offset);
            normalized.set("rounds", json.valueToTree(rounds));
        } else if (lesson.startsWith("matrix")) {
            for (String name : List.of("rows", "columns", "phase", "targets", "holes", "walls", "values"))
                if (value.has(name)) normalized.set(name, value.get(name));
            if (value.hasNonNull("graph")) normalized.set("graph", value.get("graph"));
            if (value.has("stage")) {
                JsonNode round = value.path("stage");
                if (!round.isIntegralNumber() || round.intValue() < 1 || round.intValue() > 3) return null;
                normalized.put("stage", round.intValue());
            }
            if (!MatrixTrace.validatePrefix(lesson, normalized, List.of())) return null;
        } else return null;
        return normalized;
    }

    private boolean validTraversalNodes(JsonNode nodes, int count, boolean randomRules) {
        if (!nodes.isObject() || nodes.size() != count || !nodes.has("0")) return false;
        Set<Integer> values = new HashSet<>();
        for (var entry : nodes.properties()) {
            String key = entry.getKey();
            if (!key.matches("0|[1-9][0-9]?")) return false;
            int slot = Integer.parseInt(key);
            var number = entry.getValue();
            if (!TreeTraversalTrace.validSlot(slot) || !randomRules && slot >= count
                    || slot != 0 && !nodes.has(Integer.toString((slot - 1) / 2))
                    || !number.isIntegralNumber() || !number.canConvertToInt() || number.intValue() < 1
                    || number.intValue() > 99 || !values.add(number.intValue())) return false;
        }
        return true;
    }

    private List<Integer> integers(JsonNode value, int min, int max) {
        if (!value.isArray() || value.size() < min || value.size() > max) return null;
        var result = new ArrayList<Integer>();
        for (JsonNode item : value) {
            if (!item.isIntegralNumber() || !item.canConvertToInt() || item.intValue() < -1_000_000 || item.intValue() > 1_000_000)
                return null;
            result.add(item.intValue());
        }
        return result;
    }

    private boolean validTreeRound(String lesson, TreeWorkTrace.Round round) {
        if (round.nodes() == null || round.nodes().isEmpty() || round.nodes().size() > 64 || round.tasks() == null
                || round.tasks().size() > 8 || round.layoutSlots() == null || round.layoutSlots().size() > 127)
            return false;
        var values = new HashSet<Integer>();
        for (var node : round.nodes().entrySet()) {
            Integer slot = node.getKey(), value = node.getValue();
            if (slot == null || slot < 0 || slot > 126 || value == null || value < 1 || value > 99 || !values.add(value))
                return false;
            int at = slot;
            while (at > 0) {
                int parent = (at - 1) / 2;
                Integer ancestor = round.nodes().get(parent);
                if (ancestor == null || ((at & 1) == 1 ? value >= ancestor : value <= ancestor)) return false;
                at = parent;
            }
        }
        for (Integer task : round.tasks()) if (task == null || task < 1 || task > 99) return false;
        for (Integer slot : round.layoutSlots()) if (slot == null || slot < 0 || slot > 126) return false;
        if ("tree-basics".equals(lesson)) return round.tasks().isEmpty();
        if (round.tasks().isEmpty()) return false;
        return "bst-insert".equals(lesson) ? round.tasks().stream().noneMatch(values::contains)
                : round.tasks().stream().allMatch(values::contains);
    }

    private boolean validPrefix(String lesson, int stage, JsonNode input, List<GameplayActionRequest> actions) {
        try {
            if (actions.stream().anyMatch(action -> action.index() == null || action.index() < 0 || action.index() > 126
                    || action.target() != null && (action.target() < 0 || action.target() > 126))) return false;
            if (SortTrace.supports(lesson))
                return SortTrace.validatePrefix(lesson, integers(input.path("input"), 2, 32), actions, SortOrder.issued(input));
            if ("linear".equals(lesson))
                return SearchTrace.validateLinearPrefix(integers(input.path("values"), 1, 64), input.path("target").asInt(), actions);
            if ("binary".equals(lesson))
                return SearchTrace.validateBinaryPrefix(integers(input.path("values"), 1, 64), input.path("target").asInt(), actions);
            if (CollectionMixedTrace.supports(lesson)) {
                var solution = collectionSolution(lesson, input);
                return actions.size() <= solution.size() && solution.subList(0, actions.size()).equals(actions);
            }
            if (CollectionTrace.singleOperation(lesson))
                return CollectionTrace.validatePrefix(lesson, input.path("input").size(), actions,
                        input.path("collectionRulesVersion").asInt());
            if (GraphTrace.supports(lesson))
                return GraphTrace.validatePrefix(lesson, json.convertValue(input, GraphTrace.Board.class), actions);
            if ("linked-reversal".equals(lesson))
                return LinkedStructureTrace.reversalTelemetry(linkedDeck(lesson, stage, input).values(), actions, false);
            if (LinkedStructureTrace.supports(lesson))
                return LinkedStructureTrace.validatePrefix(lesson, stage, linkedDeck(lesson, stage, input), actions);
            if ("linked-traversal".equals(lesson) || "linked-search".equals(lesson))
                return linkedPrefix(input, actions, false);
            if (TreeTraversalTrace.supports(lesson))
                return treeTraversalPrefix(input, actions, false);
            if (TreeWorkTrace.supports(lesson)) return treeWorkPrefix(lesson, input, actions, false);
            if (lesson.startsWith("matrix")) return MatrixTrace.validatePrefix(lesson, input, actions);
            return false;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private boolean complete(String lesson, int stage, JsonNode input, List<GameplayActionRequest> actions) {
        try {
            if (SortTrace.supports(lesson))
                return SortTrace.verifies(lesson, integers(input.path("input"), 2, 32), actions, SortOrder.issued(input));
            if ("linear".equals(lesson))
                return SearchTrace.verifiesLinear(integers(input.path("values"), 1, 64), input.path("target").asInt(), actions);
            if ("binary".equals(lesson))
                return SearchTrace.verifiesBinary(integers(input.path("values"), 1, 64), input.path("target").asInt(), actions);
            if (CollectionMixedTrace.supports(lesson)) return collectionSolution(lesson, input).equals(actions);
            if (CollectionTrace.singleOperation(lesson))
                return CollectionTrace.verifies(lesson, input.path("input").size(), actions,
                        input.path("collectionRulesVersion").asInt());
            if (GraphTrace.supports(lesson))
                return GraphTrace.verifies(lesson, json.convertValue(input, GraphTrace.Board.class), actions);
            if ("linked-reversal".equals(lesson))
                return LinkedStructureTrace.reversalTelemetry(linkedDeck(lesson, stage, input).values(), actions, true);
            if (LinkedStructureTrace.supports(lesson))
                return LinkedStructureTrace.verifies(lesson, stage, linkedDeck(lesson, stage, input), actions);
            if ("linked-traversal".equals(lesson) || "linked-search".equals(lesson))
                return linkedPrefix(input, actions, true);
            if (TreeTraversalTrace.supports(lesson))
                return treeTraversalPrefix(input, actions, true);
            if (TreeWorkTrace.supports(lesson)) return treeWorkPrefix(lesson, input, actions, true);
            if (lesson.startsWith("matrix")) return MatrixTrace.verifies(lesson, input, actions);
            return false;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private List<GameplayActionRequest> collectionSolution(String lesson, JsonNode input) {
        return CollectionMixedTrace.solution(lesson, GameDifficulty.fromValue(input.path("difficulty").asText()),
                integers(input.path("input"), 4, 8));
    }

    private CollectionMixedTrace.Goal placementGoal(JsonNode input) {
        var goal = input.path("goal");
        var card = goal.path("cardIndex");
        var position = goal.path("position");
        if (!card.isIntegralNumber() || !card.canConvertToInt() || !position.isIntegralNumber() || !position.canConvertToInt())
            return null;
        return new CollectionMixedTrace.Goal(card.intValue(), position.intValue());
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
