package edu.algoventure.domain.game;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.request.GameplayActionRequest;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

public final class TreeTraversalTrace {
    public static final int ACTION_VERSION = 1;
    private static final int SLOT_LIMIT = 15;
    private static final List<String> DFS_ORDERS = List.of("preorder", "inorder", "postorder");
    private static final List<String> BFS_ORDERS = List.of("left-first", "right-first");

    private TreeTraversalTrace() {}

    public record Round(Map<Integer, Integer> nodes, @JsonInclude(JsonInclude.Include.NON_NULL) String order) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Board(boolean breadthFirst, boolean flexibleWithinLevel, List<Integer> sizes,
                        @JsonInclude(JsonInclude.Include.NON_NULL) List<Round> rounds,
                        @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> stageTimeLimits,
                        @JsonInclude(JsonInclude.Include.NON_NULL) Integer treeActionVersion,
                        @JsonInclude(JsonInclude.Include.NON_NULL) Integer classroomStage) {
        public Board(boolean breadthFirst, boolean flexibleWithinLevel, List<Integer> sizes, List<Round> rounds,
                     List<Integer> stageTimeLimits, Integer treeActionVersion) {
            this(breadthFirst, flexibleWithinLevel, sizes, rounds, stageTimeLimits, treeActionVersion, null);
        }
        public Board(boolean breadthFirst, boolean flexibleWithinLevel, List<Integer> sizes, List<Round> rounds) {
            this(breadthFirst, flexibleWithinLevel, sizes, rounds, null, null);
        }
    }

    public static boolean usesManualActions(JsonNode issued) {
        return issued != null && issued.path("treeActionVersion").asInt() == ACTION_VERSION;
    }

    public static boolean supports(String lesson) {
        return "tree-dfs".equals(lesson) || "tree-bfs".equals(lesson);
    }

    public static int legacySize(boolean breadthFirst, int round) {
        return breadthFirst ? 3 + 2 * round : 7;
    }

    public static boolean validSize(int size, int round) {
        return size >= 5 + 3 * round && size <= 7 + 3 * round;
    }

    public static boolean validOrder(boolean breadthFirst, String order) {
        return order != null && (breadthFirst ? BFS_ORDERS : DFS_ORDERS).contains(order);
    }

    public static boolean validSlot(int slot) {
        return slot >= 0 && slot < SLOT_LIMIT;
    }

    public static Board issue(boolean breadthFirst, boolean includeNodes, boolean randomRules) {
        return issue(breadthFirst, includeNodes, randomRules, null);
    }

    public static Board issue(boolean breadthFirst, boolean includeNodes, boolean randomRules, Integer stage) {
        int start = stage == null ? 0 : stage - 1;
        int end = stage == null ? 3 : stage;
        if (!randomRules) {
            var sizes = IntStream.range(start, end).mapToObj(i -> legacySize(breadthFirst, i)).toList();
            var rounds = includeNodes ? sizes.stream().map(size -> {
                var shape = new HashSet<Integer>();
                for (int slot = 0; slot < size; slot++) shape.add(slot);
                return new Round(TreeWorkTrace.randomizedNodes(shape), null);
            }).toList() : null;
            return new Board(breadthFirst, false, sizes, rounds, null, null, stage);
        }
        var random = ThreadLocalRandom.current();
        var orders = breadthFirst ? BFS_ORDERS : DFS_ORDERS;
        var rounds = new ArrayList<Round>();
        for (int i = start; i < end; i++) {
            int size = random.nextInt(5 + 3 * i, 8 + 3 * i);
            // Both root children make the BFS direction visible on every board.
            var shape = new HashSet<>(List.of(0, 1, 2));
            var open = new ArrayList<>(List.of(3, 4, 5, 6));
            while (shape.size() < size) {
                int slot = open.remove(random.nextInt(open.size()));
                shape.add(slot);
                if (left(slot) < SLOT_LIMIT) {
                    open.add(left(slot));
                    open.add(right(slot));
                }
            }
            rounds.add(new Round(TreeWorkTrace.randomizedNodes(shape), orders.get(random.nextInt(orders.size()))));
        }
        return new Board(breadthFirst, false, rounds.stream().map(round -> round.nodes().size()).toList(), List.copyOf(rounds), null, null, stage);
    }

    public static boolean matches(Board board, List<GameplayActionRequest> actions, int roundOffset, boolean requireComplete) {
        if (actions == null) return false;
        int first = board.sizes().size() == 3 ? roundOffset : 0;
        int cursor = 0;
        for (int round = first; round < board.sizes().size(); round++) {
            int actualRound = roundOffset + round - first;
            int size = board.sizes().get(round);
            var plan = board.rounds() == null ? null : board.rounds().get(round);
            IntPredicate exists = plan == null ? slot -> slot >= 0 && slot < size : plan.nodes()::containsKey;
            String order = orderFor(board.breadthFirst(), plan, actualRound);
            var sequence = new ArrayList<Integer>();
            if (board.breadthFirst()) breadthFirst(exists, "right-first".equals(order), sequence);
            else depthFirst(0, exists, order, sequence);
            var seen = new HashSet<Integer>();
            for (int next : sequence) {
                if (cursor == actions.size()) return !requireComplete;
                var action = actions.get(cursor++);
                if (action == null || action.index() == null || !"visit".equals(action.action())
                        || !Objects.equals(action.target(), actualRound)) return false;
                int slot = action.index();
                if (!exists.test(slot) || !seen.add(slot)) return false;
                if (board.flexibleWithinLevel() ? depth(slot) != depth(next) : slot != next) return false;
            }
        }
        return cursor == actions.size();
    }

    /** The expected input for one round. Rejected moves leave the next decision unchanged. */
    public static List<GameplayActionRequest> roundActions(Board board, int round) {
        var plan = board.rounds().get(board.rounds().size() == 1 ? 0 : round);
        IntPredicate exists = plan.nodes()::containsKey;
        var order = orderFor(board.breadthFirst(), plan, round);
        var actions = new ArrayList<GameplayActionRequest>();
        if (board.breadthFirst() || round == 0) {
            var visits = new ArrayList<Integer>();
            boolean rightFirst = "right-first".equals(order);
            if (board.breadthFirst()) breadthFirst(exists, rightFirst, visits);
            else depthFirst(0, exists, order, visits);
            for (int slot : visits) {
                actions.add(new GameplayActionRequest("visit", slot, round));
                if (round == 0) continue;
                addChild(rightFirst ? right(slot) : left(slot), exists, "enqueue", round, actions);
                addChild(rightFirst ? left(slot) : right(slot), exists, "enqueue", round, actions);
            }
        } else {
            manualDepthFirst(0, exists, order, round, actions);
        }
        return List.copyOf(actions);
    }

    private static String orderFor(boolean breadthFirst, Round plan, int round) {
        if (plan != null && plan.order() != null) return plan.order();
        return breadthFirst ? BFS_ORDERS.getFirst() : DFS_ORDERS.get(round);
    }

    private static void manualDepthFirst(int slot, IntPredicate exists, String order, int round,
                                         List<GameplayActionRequest> actions) {
        if (!exists.test(slot)) return;
        actions.add(new GameplayActionRequest("preorder".equals(order) ? "visit" : "expand", slot, round));
        addChild(right(slot), exists, "push", round, actions);
        addChild(left(slot), exists, "push", round, actions);
        manualDepthFirst(left(slot), exists, order, round, actions);
        if ("inorder".equals(order)) actions.add(new GameplayActionRequest("visit", slot, round));
        manualDepthFirst(right(slot), exists, order, round, actions);
        if ("postorder".equals(order)) actions.add(new GameplayActionRequest("visit", slot, round));
    }

    private static void addChild(int slot, IntPredicate exists, String action, int round,
                                 List<GameplayActionRequest> actions) {
        if (exists.test(slot)) actions.add(new GameplayActionRequest(action, slot, round));
    }

    private static void breadthFirst(IntPredicate exists, boolean rightFirst, List<Integer> sequence) {
        var queue = new ArrayDeque<Integer>();
        queue.addLast(0);
        while (!queue.isEmpty()) {
            int slot = queue.removeFirst();
            sequence.add(slot);
            int first = rightFirst ? right(slot) : left(slot);
            int second = rightFirst ? left(slot) : right(slot);
            if (exists.test(first)) queue.addLast(first);
            if (exists.test(second)) queue.addLast(second);
        }
    }

    private static void depthFirst(int slot, IntPredicate exists, String order, List<Integer> sequence) {
        if (!exists.test(slot)) return;
        if ("preorder".equals(order)) sequence.add(slot);
        depthFirst(left(slot), exists, order, sequence);
        if ("inorder".equals(order)) sequence.add(slot);
        depthFirst(right(slot), exists, order, sequence);
        if ("postorder".equals(order)) sequence.add(slot);
    }

    private static int left(int slot) { return 2 * slot + 1; }
    private static int right(int slot) { return 2 * slot + 2; }
    private static int depth(int slot) { return 31 - Integer.numberOfLeadingZeros(slot + 1); }
}
