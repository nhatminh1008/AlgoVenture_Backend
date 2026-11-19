package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.Objects;

public final class TreeWorkTrace {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_SLOT = 30;

    private TreeWorkTrace() {
    }

    public record Round(Map<Integer, Integer> nodes, List<Integer> tasks, List<Integer> layoutSlots) {
    }

    public static boolean supports(String lesson) {
        return switch (lesson) {
            case "tree-basics", "bst-search", "bst-insert", "bst-delete" -> true;
            default -> false;
        };
    }

    public static List<Round> issue(String lesson) {
        if ("tree-basics".equals(lesson)) {
            var full = randomizedNodes(Set.of(0, 1, 2, 3, 4, 5, 6));
            var small = Map.of(0, full.get(0), 1, full.get(1), 2, full.get(2));
            return List.of(basics(small), basics(full), basics(full));
        }
        return IntStream.range(0, 3).mapToObj(round -> issueBst(lesson, round)).toList();
    }

    private static Round basics(Map<Integer, Integer> nodes) {
        return new Round(nodes, List.of(), nodes.keySet().stream().sorted().toList());
    }

    private static Round issueBst(String lesson, int round) {
        int count = RANDOM.nextInt(5 + 3 * round, 8 + 3 * round);
        var shape = new HashSet<>(List.of(0, 1, 2));
        var open = new ArrayList<>(List.of(3, 4, 5, 6));

        if ("bst-delete".equals(lesson) && round == 1) {
            // Leave one of these siblings empty so there is always a one-child node.
            int child = grow(shape, open);
            open.remove(Integer.valueOf(child % 2 == 1 ? child + 1 : child - 1));
        }
        while (shape.size() < count) grow(shape, open);

        var layout = new HashSet<>(shape);
        if ("bst-insert".equals(lesson)) {
            var inserted = new ArrayList<Integer>();
            for (int i = 0; i <= round; i++) {
                int slot = grow(shape, open);
                inserted.add(slot);
                int parent = (slot - 1) / 2;
                layout.add(left(parent));
                layout.add(right(parent));
            }
            var nodes = randomizedNodes(shape);
            var tasks = inserted.stream().map(nodes::remove).toList();
            return new Round(nodes, tasks, layout.stream().sorted().toList());
        }

        var nodes = randomizedNodes(shape);
        var candidates = shape.stream().filter(slot -> "bst-delete".equals(lesson)
                ? childCount(shape, slot) == round : depth(slot) >= 2).toList();
        int target = candidates.get(RANDOM.nextInt(candidates.size()));
        return new Round(nodes, List.of(nodes.get(target)), layout.stream().sorted().toList());
    }

    private static int grow(Set<Integer> shape, List<Integer> open) {
        int slot = open.remove(RANDOM.nextInt(open.size()));
        shape.add(slot);
        if (left(slot) <= MAX_SLOT) {
            open.add(left(slot));
            open.add(right(slot));
        }
        return slot;
    }

    private static int childCount(Set<Integer> shape, int slot) {
        return (shape.contains(left(slot)) ? 1 : 0) + (shape.contains(right(slot)) ? 1 : 0);
    }

    public static boolean verifies(String lesson, List<Round> rounds, List<GameplayActionRequest> actions) {
        if (actions == null) return false;
        var trace = new Trace(actions);
        return replay(lesson, rounds, trace);
    }

    public static boolean validatePrefix(String lesson, List<Round> rounds, List<GameplayActionRequest> actions) {
        if (!supports(lesson) || rounds == null || rounds.isEmpty() || rounds.size() > 3 || actions == null
                || rounds.stream().anyMatch(r -> r == null || r.nodes() == null || r.tasks() == null
                || r.nodes().isEmpty() || r.nodes().size() > 127)
                || actions.stream().anyMatch(a -> a == null || a.index() == null || a.index() < 0
                || a.index() > 126 || a.target() != null && a.target() < 0)) return false;
        try {
            return replay(lesson, rounds, new Trace(actions, true));
        } catch (IncompletePrefix expected) {
            return true;
        } catch (IndexOutOfBoundsException | NullPointerException invalid) {
            return false;
        }
    }

    public static boolean validateRoundPrefix(String lesson, int roundIndex, Round round, List<GameplayActionRequest> actions) {
        return replayRound(lesson, roundIndex, round, actions, true);
    }

    public static boolean verifiesRound(String lesson, int roundIndex, Round round, List<GameplayActionRequest> actions) {
        return replayRound(lesson, roundIndex, round, actions, false);
    }

    private static boolean replayRound(String lesson, int roundIndex, Round round, List<GameplayActionRequest> actions, boolean prefix) {
        if (!supports(lesson) || roundIndex < 0 || roundIndex > 2 || round == null || round.nodes() == null
                || round.nodes().isEmpty() || round.tasks() == null || actions == null
                || actions.stream().anyMatch(a -> a == null || a.index() == null || a.index() < 0
                || a.index() > 126 || a.target() != null && a.target() < 0)) return false;
        if ("tree-basics".equals(lesson) && roundIndex != 1)
            return replayBasicsGestures(roundIndex, round, actions, prefix);
        var trace = new Trace(actions, prefix);
        try {
            if (!actions.isEmpty() && "round".equals(actions.getFirst().action())
                    && !trace.take("round", roundIndex, null)) return false;
            boolean complete = "tree-basics".equals(lesson) ? verifyBasics(round, roundIndex, trace)
                    : verifyBst(lesson, round, trace);
            return complete && !trace.remaining();
        } catch (IncompletePrefix unfinished) {
            return prefix;
        } catch (NullPointerException | IndexOutOfBoundsException invalid) {
            return false;
        }
    }

    private static boolean replayBasicsGestures(int roundIndex, Round round, List<GameplayActionRequest> actions, boolean prefix) {
        var board = new HashMap<Integer, Integer>();
        var available = new HashSet<>(round.nodes().values());
        for (int step = 0; step < actions.size(); step++) {
            var a = actions.get(step);
            if (step == 0 && "round".equals(a.action())) {
                if (a.index() != roundIndex || a.target() != null) return false;
                continue;
            }
            if (board.size() == round.nodes().size()) return false;
            if ("remove".equals(a.action())) {
                if (a.target() != null || !board.containsKey(a.index())) return false;
                detach(board, a.index());
            } else if ("node".equals(a.action())) {
                if (a.target() == null || !available.contains(a.target()) || board.containsValue(a.target()))
                    return false;
                int slot = 0;
                while (board.containsKey(slot)) slot = a.target() < board.get(slot) ? left(slot) : right(slot);
                if (a.index() != slot) return false;
                board.put(slot, a.target());
            } else return false;
        }
        return prefix || board.size() == round.nodes().size();
    }

    private static void detach(Map<Integer, Integer> board, int slot) {
        if (board.remove(slot) == null) return;
        detach(board, left(slot));
        detach(board, right(slot));
    }

    private static boolean replay(String lesson, List<Round> rounds, Trace trace) {
        for (int round = 0; round < rounds.size(); round++) {
            if (!trace.take("round", round, null)) return false;
            var plan = rounds.get(round);
            if ("tree-basics".equals(lesson)) {
                if (!verifyBasics(plan, round, trace)) return false;
            } else if (!verifyBst(lesson, plan, trace)) return false;
        }
        return !trace.remaining();
    }

    private static boolean verifyBasics(Round plan, int round, Trace trace) {
        if (round == 1) {
            var seen = new HashSet<Integer>();
            for (int n = 0; n < 6; n++) {
                var action = trace.next();
                if (action == null || !"label".equals(action.action()) || action.target() == null
                        || !plan.nodes().containsKey(action.index()) || !seen.add(action.target())) return false;
                int slot = action.index();
                boolean hasChildren = plan.nodes().containsKey(left(slot)) || plan.nodes().containsKey(right(slot));
                boolean valid = switch (action.target()) {
                    case 0 -> slot == 0;
                    case 1 -> !hasChildren;
                    case 2 -> hasChildren;
                    case 3 -> depth(slot) == 2;
                    case 4 -> depth(slot) == 0;
                    case 5 -> depth(slot) == 1;
                    default -> false;
                };
                if (!valid) return false;
            }
            return true;
        }
        var values = new HashSet<>(plan.nodes().values());
        var board = new HashMap<Integer, Integer>();
        for (int n = 0; n < plan.nodes().size(); n++) {
            var action = trace.next();
            if (action == null || !"node".equals(action.action()) || !values.remove(action.target())
                    || board.putIfAbsent(action.index(), action.target()) != null) return false;
            if (trace.prefix && !validPartialTree(board)) return false;
        }
        var visited = new HashSet<Integer>();
        return validTree(board, 0, 0, 100, visited) && visited.size() == board.size();
    }

    private static boolean validTree(Map<Integer, Integer> board, int slot, int min, int max, Set<Integer> visited) {
        Integer value = board.get(slot);
        return value == null || value > min && value < max && visited.add(slot)
                && validTree(board, left(slot), min, value, visited) && validTree(board, right(slot), value, max, visited);
    }

    private static boolean validPartialTree(Map<Integer, Integer> board) {
        for (var entry : board.entrySet()) {
            int child = entry.getKey();
            while (child > 0) {
                int parent = (child - 1) / 2;
                Integer ancestor = board.get(parent);
                if (ancestor != null && (child == left(parent) ? entry.getValue() >= ancestor : entry.getValue() <= ancestor))
                    return false;
                child = parent;
            }
        }
        return true;
    }

    private static boolean verifyBst(String lesson, Round plan, Trace trace) {
        var nodes = new HashMap<>(plan.nodes());
        for (int value : plan.tasks()) {
            int slot = 0;
            while (nodes.containsKey(slot)) {
                if (!trace.take("visit", slot, null)) return false;
                int current = nodes.get(slot);
                if (current == value) break;
                slot = value < current ? left(slot) : right(slot);
            }
            if ("bst-insert".equals(lesson)) {
                if (nodes.containsKey(slot) || !trace.take("insert", slot, value)) return false;
                nodes.put(slot, value);
            } else if (!nodes.containsKey(slot)) return false;
            else if ("bst-delete".equals(lesson) && !verifyDeletion(nodes, slot, trace)) return false;
        }
        return true;
    }

    private static boolean verifyDeletion(Map<Integer, Integer> nodes, int slot, Trace trace) {
        if (!trace.take("remove", slot, null)) return false;
        int left = left(slot), right = right(slot);
        if (!nodes.containsKey(left)) return !nodes.containsKey(right) || trace.take("replace", right, slot);
        if (!nodes.containsKey(right)) return trace.take("replace", left, slot);
        int successor = right;
        while (true) {
            if (!trace.take("visit", successor, null)) return false;
            if (!nodes.containsKey(left(successor))) break;
            successor = left(successor);
        }
        return trace.take("replace", successor, slot)
                && (!nodes.containsKey(right(successor)) || trace.take("replace", right(successor), successor));
    }

    public static Map<Integer, Integer> randomizedNodes(Set<Integer> shape) {
        var values = new ArrayList<>(IntStream.rangeClosed(1, 99).boxed().toList());
        Collections.shuffle(values, RANDOM);
        var sorted = values.subList(0, shape.size()).stream().sorted().iterator();
        var slots = new ArrayList<Integer>();
        inOrder(shape, 0, slots);
        var nodes = new HashMap<Integer, Integer>();
        for (int slot : slots) nodes.put(slot, sorted.next());
        return nodes;
    }

    private static void inOrder(Set<Integer> shape, int slot, List<Integer> slots) {
        if (!shape.contains(slot)) return;
        inOrder(shape, left(slot), slots);
        slots.add(slot);
        inOrder(shape, right(slot), slots);
    }

    private static int left(int slot) {
        return 2 * slot + 1;
    }

    private static int right(int slot) {
        return 2 * slot + 2;
    }

    private static int depth(int slot) {
        return 31 - Integer.numberOfLeadingZeros(slot + 1);
    }

    private static final class Trace {
        private final List<GameplayActionRequest> actions;
        private int cursor;
        private final boolean prefix;

        Trace(List<GameplayActionRequest> actions) {
            this(actions, false);
        }

        Trace(List<GameplayActionRequest> actions, boolean prefix) {
            this.actions = actions;
            this.prefix = prefix;
        }

        boolean remaining() {
            return cursor < actions.size();
        }

        GameplayActionRequest next() {
            if (remaining()) return actions.get(cursor++);
            if (prefix) throw new IncompletePrefix();
            return null;
        }

        boolean take(String kind, int index, Integer target) {
            var action = next();
            return action != null && kind.equals(action.action()) && action.index() == index
                    && Objects.equals(action.target(), target);
        }
    }

    private static final class IncompletePrefix extends RuntimeException {
        IncompletePrefix() {
            super(null, null, false, false);
        }
    }
}
