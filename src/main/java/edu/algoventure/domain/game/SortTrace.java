package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import java.util.Objects;

public final class SortTrace {
    private SortTrace() {
    }

    public static boolean supports(String lesson) {
        return switch (lesson) {
            case "selection", "insertion", "merge", "quick" -> true;
            default -> false;
        };
    }

    public static boolean verifies(String lesson, List<Integer> input, List<GameplayActionRequest> actions) {
        if (actions == null) return false;
        var trace = new Trace(actions);
        boolean won = switch (lesson) {
            case "selection" -> selection(input, trace);
            case "insertion" -> insertion(input, trace);
            case "merge" -> merge(input, trace);
            case "quick" -> quick(input, trace);
            default -> false;
        };
        return won && !trace.remaining();
    }

    public static boolean verifies(String lesson, List<Integer> input, List<GameplayActionRequest> actions, String order) {
        return verifies(lesson, "quick".equals(lesson) ? input : SortOrder.normalize(input, order), actions);
    }

    public static boolean validatePrefix(String lesson, List<Integer> input, List<GameplayActionRequest> actions, String order) {
        return validatePrefix(lesson, "quick".equals(lesson) ? input : SortOrder.normalize(input, order), actions);
    }

    public static boolean validateMergeSlot(List<Integer> input, List<GameplayActionRequest> prefix,
                                            String action, int itemId, int targetGroup, int slot, String order) {
        return validateMergeSlot(SortOrder.normalize(input, order), prefix, action, itemId, targetGroup, slot);
    }

    /**
     * Replays only supplied decisions; reaching the next decision is a valid unfinished prefix.
     */
    public static boolean validatePrefix(String lesson, List<Integer> input, List<GameplayActionRequest> actions) {
        if (!supports(lesson) || input == null || input.size() < 2 || input.size() > 64
                || input.stream().anyMatch(Objects::isNull) || actions == null
                || actions.stream().anyMatch(a -> a == null || a.index() == null || a.index() < 0
                || a.target() != null && a.target() < 0)) return false;
        var trace = new Trace(actions, true);
        try {
            boolean won = switch (lesson) {
                case "selection" -> selection(input, trace);
                case "insertion" -> insertion(input, trace);
                case "merge" -> merge(input, trace);
                case "quick" -> quick(input, trace);
                default -> false;
            };
            return won && !trace.remaining();
        } catch (IncompletePrefix expected) {
            return true;
        } catch (IndexOutOfBoundsException | IllegalArgumentException malformed) {
            return false;
        }
    }

    private static final class IncompletePrefix extends RuntimeException {
        IncompletePrefix() {
            super(null, null, false, false);
        }
    }

    private static ArrayList<Integer> ids(int size) {
        return new ArrayList<>(IntStream.range(0, size).boxed().toList());
    }

    private static boolean selection(List<Integer> input, Trace trace) {
        var cards = ids(input.size());
        for (int first = 0; first < cards.size() - 1; first++) {
            var suffix = cards.subList(first, cards.size());
            int minimum = suffix.stream().mapToInt(input::get).min().orElseThrow();
            if (input.get(cards.get(first)) == minimum) continue;
            int picked = trace.take("select");
            if (!suffix.contains(picked) || input.get(picked) != minimum) return false;
            Collections.swap(cards, first, cards.indexOf(picked));
        }
        return true;
    }

    private static boolean insertion(List<Integer> input, Trace trace) {
        for (var move : InsertionTrace.plan(input)) {
            if (trace.take(move.action()) != move.card()) return false;
        }
        return true;
    }

    private static boolean quick(List<Integer> input, Trace trace) {
        var pending = new ArrayList<List<Integer>>();
        pending.add(ids(input.size()));
        while (!pending.isEmpty()) {
            int pivot = trace.take("pivot");
            var branch = pending.stream().filter(group -> group.contains(pivot)).findFirst().orElse(null);
            if (branch == null) return false;
            pending.remove(branch);
            var remaining = new ArrayList<>(branch);
            remaining.remove(Integer.valueOf(pivot));
            var small = new ArrayList<Integer>();
            var large = new ArrayList<Integer>();
            while (!remaining.isEmpty()) {
                var action = trace.next();
                if (action == null || action.target() != null || !remaining.remove(action.index())) return false;
                int id = action.index();
                int comparison = Integer.compare(input.get(id), input.get(pivot));
                if (!action.action().equals(comparison < 0 ? "small" : comparison > 0 ? "large" : "equal"))
                    return false;
                if (comparison < 0) small.add(id);
                if (comparison > 0) large.add(id);
            }
            if (small.size() > 1) pending.add(small);
            if (large.size() > 1) pending.add(large);
        }
        return true;
    }

    private static boolean merge(List<Integer> input, Trace trace) {
        var groups = new ArrayList<Group>();
        build(groups, 0, input.size(), 0);
        int[] owners = new int[input.size()];
        int maxDepth = groups.stream().mapToInt(group -> group.depth).max().orElseThrow();
        for (int depth = 0; depth < maxDepth; depth++) {
            // Groups in the same row can interleave. Finish the row before descending.
            final int row = depth;
            int moves = groups.stream().filter(group -> group.depth == row && !group.leaf())
                    .mapToInt(group -> group.count).sum();
            for (int move = 0; move < moves; move++) {
                var action = trace.next();
                if (!validMergeAction(action, "split", input.size(), groups.size())) return false;
                int id = action.index();
                Group source = groups.get(owners[id]);
                Group target = groups.get(action.target());
                if (source.depth != depth || source.leaf() || target != source.left && target != source.right
                        || id < target.start || id >= target.start + target.count) return false;
                owners[id] = target.id;
            }
        }
        for (int depth = maxDepth - 1; depth >= 0; depth--) {
            final int row = depth;
            int moves = groups.stream().filter(group -> group.depth == row && !group.leaf())
                    .mapToInt(group -> group.count).sum();
            for (int move = 0; move < moves; move++) {
                var action = trace.next();
                if (!validMergeAction(action, "merge", input.size(), groups.size())) return false;
                int id = action.index();
                Group source = groups.get(owners[id]);
                Group target = groups.get(action.target());
                if (target.depth != depth || target.leaf() || source != target.left && source != target.right
                        || source.head() != id) return false;
                Group other = source == target.left ? target.right : target.left;
                int otherHead = other.head();
                if (otherHead >= 0 && input.get(otherHead) < input.get(id)) return false;
                source.taken++;
                target.output.add(id);
                owners[id] = target.id;
            }
        }
        return groups.getFirst().output.size() == input.size();
    }

    /**
     * Checks the physical slot omitted from the older completion proof's group-only action.
     */
    public static boolean validateMergeSlot(List<Integer> input, List<GameplayActionRequest> prefix,
                                            String action, int itemId, int targetGroup, int slot) {
        if (input == null || prefix == null || slot < 0) return false;
        var candidate = new ArrayList<>(prefix);
        candidate.add(new GameplayActionRequest(action, itemId, targetGroup));
        if (!validatePrefix("merge", input, candidate)) return false;
        var groups = new ArrayList<Group>();
        build(groups, 0, input.size(), 0);
        int[] owners = new int[input.size()];
        for (var previous : prefix) {
            int id = previous.index();
            var target = groups.get(previous.target());
            if ("merge".equals(previous.action())) {
                groups.get(owners[id]).taken++;
                target.output.add(id);
            }
            owners[id] = target.id;
        }
        var target = groups.get(targetGroup);
        return slot < target.count && slot == ("split".equals(action) ? itemId - target.start : target.output.size());
    }

    private static boolean validMergeAction(GameplayActionRequest action, String kind, int size, int groups) {
        return action != null && kind.equals(action.action()) && action.index() < size
                && action.target() != null && action.target() < groups;
    }

    private static Group build(List<Group> groups, int start, int count, int depth) {
        var group = new Group(groups.size(), start, count, depth);
        groups.add(group);
        if (group.leaf()) group.output.add(start);
        else {
            int middle = count / 2;
            group.left = build(groups, start, middle, depth + 1);
            group.right = build(groups, start + middle, count - middle, depth + 1);
        }
        return group;
    }

    private static final class Group {
        final int id, start, count, depth;
        final List<Integer> output = new ArrayList<>();
        Group left, right;
        int taken;

        Group(int id, int start, int count, int depth) {
            this.id = id;
            this.start = start;
            this.count = count;
            this.depth = depth;
        }

        boolean leaf() {
            return count == 1;
        }

        int head() {
            return taken < output.size() ? output.get(taken) : -1;
        }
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

        int take(String kind) {
            var action = next();
            return action != null && kind.equals(action.action()) && action.target() == null ? action.index() : -1;
        }
    }
}
