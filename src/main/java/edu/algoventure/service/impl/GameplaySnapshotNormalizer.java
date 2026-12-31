package edu.algoventure.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.algoventure.domain.game.CollectionMixedTrace;
import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.domain.game.GraphTrace;
import edu.algoventure.domain.game.LinkedStructureTrace;
import edu.algoventure.domain.game.MatrixTrace;
import edu.algoventure.domain.game.SortOrder;
import edu.algoventure.domain.game.SortTrace;
import edu.algoventure.domain.game.TreeTraversalTrace;
import edu.algoventure.domain.game.TreeWorkTrace;
import edu.algoventure.enums.GameDifficulty;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class GameplaySnapshotNormalizer {
    private GameplaySnapshotNormalizer() {}

    static JsonNode normalize(ObjectMapper json, String lesson, int stage, JsonNode value, boolean serverInput) {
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
            if (value.hasNonNull("dijkstraTraceBack") && !value.path("dijkstraTraceBack").isBoolean()) return null;
            var board = json.convertValue(value, GraphTrace.Board.class);
            if (!GraphTrace.validBoard(lesson, board)) return null;
            var edges = board.edges().stream().sorted(Comparator.comparingInt(GraphTrace.Edge::from).thenComparingInt(GraphTrace.Edge::to)).toList();
            if (!serverInput) {
                boolean presetMatches = java.util.stream.IntStream.range(0, 3).anyMatch(level ->
                        (!Boolean.TRUE.equals(board.dijkstraTraceBack()) || level == 2)
                                && matchesGraphPreset(board.budget(), edges, GraphTrace.board(lesson, level)));
                boolean legacyHard = "dijkstra".equals(lesson) && board.dijkstraTraceBack() == null
                        && matchesGraphPreset(board.budget(), edges, GraphTrace.legacyDijkstraHardBoard());
                if (!presetMatches && !legacyHard) return null;
            }
            return json.valueToTree(new GraphTrace.Board(edges, board.budget(), board.manualDiscovery(), null,
                    board.dfsStackVersion(), board.dijkstraTraceBack()));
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
            int offset = value.path("roundIndex").asInt(value.path("classroomStage").asInt(1) - 1);
            boolean flexible = breadth && value.path("flexibleWithinLevel").asBoolean(false);
            if (sizes == null || offset < 0 || offset > 2 || sizes.size() < 3 && offset + sizes.size() > 3
                    || value.path("breadthFirst").asBoolean(!breadth) != breadth) return null;

            var rounds = value.path("rounds");
            boolean hasRounds = !rounds.isMissingNode() && !rounds.isNull();
            if (hasRounds && (!rounds.isArray() || rounds.size() != sizes.size()
                    || (rounds.size() != 3 && !(serverInput && rounds.size() == 1 && offset == stage - 1)))) return null;
            boolean randomRules = hasRounds && rounds.get(0).hasNonNull("order");
            if (randomRules && flexible) return null;
            for (int i = 0; i < sizes.size(); i++) {
                int size = sizes.get(i);
                if (randomRules ? !TreeTraversalTrace.validSize(size, sizes.size() == 3 ? i : offset + i)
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
                if (value.hasNonNull("nodes") && !value.get("nodes").equals(rounds.get(rounds.size() == 1 ? 0 : offset).path("nodes"))) return null;
            }
        } else if (TreeWorkTrace.supports(lesson)) {
            if (!value.path("rounds").isArray() || value.path("rounds").isEmpty() || value.path("rounds").size() > 3)
                return null;
            var rounds = json.convertValue(value.path("rounds"), new TypeReference<List<TreeWorkTrace.Round>>() {
            });
            int offset = value.path("roundIndex").asInt(value.path("classroomStage").asInt(1) - 1);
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

    private static boolean matchesGraphPreset(int budget, List<GraphTrace.Edge> edges, GraphTrace.Board preset) {
        return budget == preset.budget() && edges.size() == preset.edges().size() && edges.containsAll(preset.edges());
    }

    private static boolean validTraversalNodes(JsonNode nodes, int count, boolean randomRules) {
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

    static List<Integer> integers(JsonNode value, int min, int max) {
        if (!value.isArray() || value.size() < min || value.size() > max) return null;
        var result = new ArrayList<Integer>();
        for (JsonNode item : value) {
            if (!item.isIntegralNumber() || !item.canConvertToInt() || item.intValue() < -1_000_000 || item.intValue() > 1_000_000)
                return null;
            result.add(item.intValue());
        }
        return result;
    }

    private static boolean validTreeRound(String lesson, TreeWorkTrace.Round round) {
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

    static CollectionMixedTrace.Goal placementGoal(JsonNode input) {
        var goal = input.path("goal");
        var card = goal.path("cardIndex");
        var position = goal.path("position");
        if (!card.isIntegralNumber() || !card.canConvertToInt() || !position.isIntegralNumber() || !position.canConvertToInt())
            return null;
        return new CollectionMixedTrace.Goal(card.intValue(), position.intValue());
    }
}
