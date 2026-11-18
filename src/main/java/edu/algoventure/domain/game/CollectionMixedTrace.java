package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.enums.GameDifficulty;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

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
