package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class LinkedStructureTrace {
    private static final List<Integer> ORIGINAL = List.of(8, 1, 3, 6);
    private static final List<Integer> ADDITIONS = List.of(2, 5, 9);
    private static final List<Integer> REVERSAL = List.of(8, 3, 6, 1, 5);
    private static final List<List<Integer>> CONSTRUCTION = List.of(
            List.of(8, 3, 6, 1), List.of(5, 9, 2, 7, 4), List.of(5, 9, 2, 7, 4, 8));
    private static final int NULL = 0;
    private static final int HEAD = 0;

    private LinkedStructureTrace() {
    }

    public record Deck(List<Integer> values, List<Integer> supply) {
    }

    public static Deck preset(String lesson, int stage) {
        return switch (lesson) {
            case "linked-list" -> new Deck(CONSTRUCTION.get(stage - 1), List.of());
            case "linked-reversal" -> new Deck(REVERSAL.subList(0, stage + 2), List.of());
            case "linked-insertion" -> new Deck(ORIGINAL, ADDITIONS.subList(0, stage));
            case "linked-deletion" -> new Deck(ORIGINAL, List.of());
            default -> throw new IllegalArgumentException("Unsupported linked lesson");
        };
    }

    public static boolean validDeck(String lesson, int stage, Deck deck) {
        var shape = preset(lesson, stage);
        if (deck.values() == null || deck.supply() == null || deck.values().size() != shape.values().size()
                || deck.supply().size() != shape.supply().size()) return false;
        var distinct = new HashSet<Integer>();
        return java.util.stream.Stream.concat(deck.values().stream(), deck.supply().stream())
                .allMatch(value -> value != null && value >= 1 && value <= 99 && distinct.add(value));
    }

    public static boolean supports(String lesson) {
        return switch (lesson) {
            case "linked-list", "linked-insertion", "linked-deletion", "linked-reversal" -> true;
            default -> false;
        };
    }

    public static boolean verifies(String lesson, int stage, List<GameplayActionRequest> actions) {
        return verifies(lesson, stage, null, actions);
    }

    public static boolean verifies(String lesson, int stage, Deck deck, List<GameplayActionRequest> actions) {
        return replay(lesson, stage, deck, actions, true);
    }

    public static boolean validatePrefix(String lesson, int stage, List<GameplayActionRequest> actions) {
        return validatePrefix(lesson, stage, null, actions);
    }

    public static boolean validatePrefix(String lesson, int stage, Deck deck, List<GameplayActionRequest> actions) {
        return replay(lesson, stage, deck, actions, false);
    }

    private static boolean replay(String lesson, int stage, Deck deck, List<GameplayActionRequest> actions, boolean requireComplete) {
        if (!supports(lesson) || stage < 1 || stage > 3 || actions == null
                || actions.stream().anyMatch(a -> a == null || a.index() == null || a.index() < 0
                || a.target() != null && a.target() < 0)) return false;
        try {
            Deck input = deck == null ? preset(lesson, stage) : deck;
            return switch (lesson) {
                case "linked-list" -> construction(stage, input.values().size(), actions, requireComplete);
                case "linked-insertion" -> edit(stage, input, false, actions, requireComplete);
                case "linked-deletion" -> edit(stage, input, true, actions, requireComplete);
                case "linked-reversal" -> reversal(input.values(), actions, requireComplete);
                default -> false;
            };
        } catch (IndexOutOfBoundsException | NullPointerException invalid) {
            return false;
        }
    }

    /**
     * Gesture replay for Unity reversal; the completion endpoint separately verifies its final proof.
     */
    public static boolean validateReversalTelemetryPrefix(int stage, List<GameplayActionRequest> actions) {
        return reversalTelemetry(preset("linked-reversal", stage).values(), actions, false);
    }

    public static boolean verifiesReversalTelemetry(int stage, List<GameplayActionRequest> actions) {
        return reversalTelemetry(preset("linked-reversal", stage).values(), actions, true);
    }

    public static boolean reversalTelemetry(List<Integer> values, List<GameplayActionRequest> actions, boolean requireComplete) {
        if (actions == null) return false;
        var links = new HashMap<Integer, Integer>();
        for (int i = 0; i < values.size(); i++) links.put(values.get(i), successor(values, i));
        int cursor = 0, head = values.getFirst();
        boolean complete = false;
        for (var a : actions) {
            if (a == null || a.index() == null || a.target() == null || complete) return false;
            int target = a.target();
            if ("pointer".equals(a.action())) {
                if (a.index() < 0 || a.index() > 2 || !values.contains(target)) return false;
                cursor = values.indexOf(target) - (a.index() - 1);
                continue;
            }
            if (!"link".equals(a.action()) || !links.containsKey(a.index()) || target != 0 && !links.containsKey(target)
                    || cursor < 0 || cursor >= values.size()) return false;
            int previous = cursor > 0 ? values.get(cursor - 1) : 0;
            if (target != previous) return false;
            links.put(a.index(), target);
            complete = true;
            for (int i = 0; i < values.size(); i++) {
                if (links.get(values.get(i)) != (i == 0 ? 0 : values.get(i - 1))) complete = false;
            }
            if (complete) head = values.getLast();
            var reachable = new HashSet<Integer>();
            follow(links, head, reachable);
            for (int offset = -1; offset <= 1; offset++) {
                int position = cursor + offset;
                if (position >= 0 && position < values.size()) follow(links, values.get(position), reachable);
            }
            if (!reachable.containsAll(values)) return false;
            for (int start : values) {
                var path = new HashSet<Integer>();
                for (int at = start; at != 0; at = links.get(at)) if (!path.add(at)) return false;
            }
        }
        return !requireComplete || complete;
    }

    private static void follow(Map<Integer, Integer> links, int start, Set<Integer> seen) {
        for (int at = start; at != 0 && seen.add(at); at = links.get(at)) {
        }
    }

    private static boolean construction(int stage, int count, List<GameplayActionRequest> actions, boolean requireComplete) {
        var seen = new HashSet<Integer>();
        if (stage == 1) {
            return actions.size() <= 6 && (!requireComplete || actions.size() == 6) && actions.stream().allMatch(action -> "discover".equals(action.action())
                    && action.index() < 6 && action.target() == null && seen.add(action.index()));
        }
        return actions.size() <= 5 && (!requireComplete || actions.size() == 5) && actions.stream().allMatch(action -> "label".equals(action.action())
                && action.index() >= 1 && action.index() <= 5 && seen.add(action.index()) && action.target() != null
                && action.target() < (action.index() <= 2 ? count : 1));
    }

    private static boolean edit(int stage, Deck deck, boolean deletion, List<GameplayActionRequest> actions, boolean requireComplete) {
        var original = deck.values();
        var slots = new ArrayList<>(original);
        var links = new HashMap<Integer, Integer>();
        links.put(HEAD, original.getFirst());
        for (int i = 0; i < slots.size(); i++) links.put(slots.get(i), successor(slots, i));
        var additions = deck.supply();
        var removals = original.subList(0, stage);
        for (var action : actions) {
            int source = action.index();
            Integer target = action.target();
            switch (action.action()) {
                case "place" -> {
                    if (deletion || !additions.contains(source) || links.containsKey(source) || target == null || target > slots.size())
                        return false;
                    slots.add(target.intValue(), source);
                    links.put(source, NULL);
                }
                case "connect" -> {
                    if (target == null || !links.containsKey(source) || !links.containsKey(target) || source == target.intValue()
                            || target.equals(links.get(source))) return false;
                    if (deletion) {
                        int removed = links.get(source);
                        if (!removals.contains(removed) || target.intValue() != links.get(removed).intValue()
                                || source != HEAD && !reachable(links).contains(source)) return false;
                        links.put(source, target);
                    } else {
                        int slot = slots.indexOf(source);
                        if (target.intValue() != successor(slots, slot)
                                || additions.contains(target) && links.get(target) != successor(slots, slot + 1))
                            return false;
                        var before = reachable(links);
                        links.put(source, target);
                        if (!reachable(links).containsAll(before)) return false;
                    }
                }
                case "discard" -> {
                    if (!deletion || target != null || !removals.contains(source) || !slots.contains(source)
                            || links.containsValue(source)) return false;
                    links.remove(source);
                    slots.remove(Integer.valueOf(source));
                }
                default -> {
                    return false;
                }
            }
        }
        return !requireComplete || (deletion ? slots.equals(original.subList(stage, original.size()))
                : slots.size() == original.size() + stage && slots.containsAll(additions))
                && chainMatches(slots, links);
    }

    private static boolean reversal(List<Integer> values, List<GameplayActionRequest> actions, boolean requireComplete) {
        var expected = values.reversed();
        if (actions.size() > expected.size() + 1 || requireComplete && actions.size() != expected.size() + 1)
            return false;
        var links = new HashMap<Integer, Integer>();
        for (var action : actions) {
            if ("head".equals(action.action()) && action.target() == null) {
                if (!expected.getFirst().equals(action.index())) return false;
                if (links.putIfAbsent(HEAD, action.index()) != null) return false;
            } else if ("link".equals(action.action()) && expected.contains(action.index()) && action.target() != null) {
                if (action.target() != successor(expected, expected.indexOf(action.index()))) return false;
                if (links.putIfAbsent(action.index(), action.target()) != null) return false;
            } else return false;
        }
        return !requireComplete || chainMatches(expected, links);
    }

    private static boolean chainMatches(List<Integer> slots, Map<Integer, Integer> links) {
        if (!slots.getFirst().equals(links.get(HEAD))) return false;
        for (int i = 0; i < slots.size(); i++) {
            if (!Integer.valueOf(successor(slots, i)).equals(links.get(slots.get(i)))) return false;
        }
        return true;
    }

    private static int successor(List<Integer> slots, int i) {
        return i + 1 < slots.size() ? slots.get(i + 1) : NULL;
    }

    private static Set<Integer> reachable(Map<Integer, Integer> links) {
        var seen = new HashSet<Integer>();
        for (int value = links.get(HEAD); value != NULL && seen.add(value); value = links.get(value)) {
            // Follow each reachable pointer once.
        }
        return seen;
    }
}
