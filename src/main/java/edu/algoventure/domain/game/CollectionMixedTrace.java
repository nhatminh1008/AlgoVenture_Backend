package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.enums.GameDifficulty;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Cards are identified by their input index, including the cards waiting to enter. */
public final class CollectionMixedTrace {
    public static final int HARD_ROUND_STEPS = 4;
    private CollectionMixedTrace() {}

    public static boolean supports(String lesson) {
        return "stack-mixed".equals(lesson) || "queue-mixed".equals(lesson);
    }

    public static int inputSize(GameDifficulty difficulty) {
        return switch (difficulty) {
            case EASY -> 4;
            case MEDIUM -> 6;
            case HARD -> 8;
        };
    }

    public static boolean validInput(List<Integer> input, GameDifficulty difficulty) {
        return input.size() == inputSize(difficulty) && input.stream().distinct().count() == input.size()
                && input.stream().allMatch(value -> value >= 1 && value <= 19);
    }

    public static boolean inOrder(boolean queue, List<Integer> values, String sortOrder) {
        boolean increasing = queue != "descending".equals(sortOrder);
        for (int i = 1; i < values.size(); i++) {
            int comparison = Integer.compare(values.get(i - 1), values.get(i));
            if (increasing ? comparison >= 0 : comparison <= 0) return false;
        }
        return true;
    }

    public record Goal(int cardIndex, int position) {}

    public static int initialGoalCards(GameDifficulty difficulty) {
        return inputSize(difficulty) - 1;
    }

    public static boolean validGoal(boolean queue, GameDifficulty difficulty, Goal goal) {
        if (goal == null || difficulty == GameDifficulty.HARD || goal.cardIndex() < 0
                || goal.cardIndex() >= inputSize(difficulty)) return false;
        int initial = initialGoalCards(difficulty);
        boolean outside = goal.cardIndex() == initial;
        int last = outside ? initial : initial - 1;
        int original = queue ? goal.cardIndex() : initial - 1 - goal.cardIndex();
        return goal.position() >= 0 && goal.position() <= last && (outside || original != goal.position())
                && (difficulty != GameDifficulty.EASY || goal.position() == 0 || goal.position() == last);
    }

    /** A free-operation round replays legal Stack or Queue operations against its issued deck. */
    public static final class Placement {
        private final boolean queue;
        private final int initial, size;
        private final Goal goal;
        private final List<Integer> values;
        private final String sortOrder;
        private final List<Integer> cards = new ArrayList<>();
        private boolean finished;
        private int moves;

        public Placement(boolean queue, GameDifficulty difficulty, Goal goal) {
            this(queue, inputSize(difficulty), initialGoalCards(difficulty), goal, null, null);
        }

        public Placement(boolean queue, List<Integer> values, String sortOrder) {
            this(queue, values.size(), values.size(), null, List.copyOf(values), sortOrder);
        }

        private Placement(boolean queue, int size, int initial, Goal goal, List<Integer> values, String sortOrder) {
            this.queue = queue;
            this.goal = goal;
            this.size = size;
            this.initial = initial;
            this.values = values;
            this.sortOrder = sortOrder;
            for (int id = 0; id < initial; id++) cards.add(id);
        }

        public List<Integer> cards() { return List.copyOf(cards); }
        public boolean finished() { return finished; }
        public int moves() { return moves; }

        public boolean apply(GameplayActionRequest action) {
            if (finished || action.target() != null || action.index() == null) return false;
            int index = action.index();
            if (index < 0 || index >= size) return false;
            int end = queue ? 0 : cards.size() - 1;
            if (Objects.equals(action.action(), queue ? "enqueue" : "push")) {
                if (cards.contains(index)) return false;
                cards.add(index);
            } else if ("check".equals(action.action())) {
                if (goal == null || index != goal.cardIndex() || !reached()) return false;
                finished = true;
                return true;
            } else {
                if (cards.isEmpty() || cards.get(end) != index) return false;
                if (Objects.equals(action.action(), queue ? "dequeue" : "pop")) cards.remove(end);
                else if (!"peek".equals(action.action())) return false;
            }
            moves++;
            if (values != null && cards.size() == size)
                finished = inOrder(queue, cards.stream().map(values::get).toList(), sortOrder);
            return true;
        }

        private boolean reached() {
            int required = goal.cardIndex() == initial ? size : initial;
            return cards.size() == required && (required == size || !cards.contains(initial))
                    && cards.get(queue ? goal.position() : required - 1 - goal.position()) == goal.cardIndex();
        }
    }

    public static List<GameplayActionRequest> solution(String lesson, GameDifficulty difficulty, List<Integer> values) {
        boolean queue = "queue-mixed".equals(lesson);
        var plan = new Plan(queue);
        int initial = switch (difficulty) {
            case EASY -> 3;
            case MEDIUM -> 4;
            case HARD -> 5;
        };
        for (int i = 0; i < initial; i++) plan.cards.addLast(i);
        switch (difficulty) {
            case EASY -> {
                plan.add(initial);
                plan.peek();
                plan.remove();
            }
            case MEDIUM -> {
                plan.remove();
                plan.add(initial);
                plan.peek();
                plan.remove();
                plan.add(initial + 1);
            }
            case HARD -> {
                for (int incoming = initial; incoming < values.size(); incoming++) {
                    int inspected = plan.peek();
                    if (isEven(values.get(inspected))) {
                        plan.remove();
                        plan.add(incoming);
                    } else {
                        plan.add(incoming);
                        plan.remove();
                    }
                    plan.remove();
                }
            }
        }
        return List.copyOf(plan.steps);
    }

    public static boolean isEven(int value) {
        return value % 2 == 0;
    }

    private static final class Plan {
        private final boolean queue;
        private final ArrayDeque<Integer> cards = new ArrayDeque<>();
        private final List<GameplayActionRequest> steps = new ArrayList<>();

        private Plan(boolean queue) {
            this.queue = queue;
        }

        private void add(int index) {
            cards.addLast(index);
            steps.add(new GameplayActionRequest(queue ? "enqueue" : "push", index, null));
        }

        private int peek() {
            int index = queue ? cards.getFirst() : cards.getLast();
            steps.add(new GameplayActionRequest("peek", index, null));
            return index;
        }

        private void remove() {
            int index = queue ? cards.removeFirst() : cards.removeLast();
            steps.add(new GameplayActionRequest(queue ? "dequeue" : "pop", index, null));
        }
    }
}
