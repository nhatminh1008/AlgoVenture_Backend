package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;

import java.util.List;

public final class SearchTrace {
    private SearchTrace() {
    }

    public static boolean validateLinearPrefix(List<Integer> values, int target, List<GameplayActionRequest> actions) {
        if (values == null || actions == null || !values.contains(target)) return false;
        int found = values.indexOf(target);
        if (actions.size() > found + 2) return false;
        for (int i = 0; i < actions.size(); i++) {
            var action = actions.get(i);
            if (action == null || action.index() == null || action.target() != null
                    || !matches(action, i <= found ? "scan" : "claim", i <= found ? i : found)) return false;
        }
        return true;
    }

    public static boolean validateBinaryPrefix(List<Integer> values, int target, List<GameplayActionRequest> actions) {
        if (values == null || values.isEmpty() || actions == null || !values.contains(target)) return false;
        for (int i = 1; i < values.size(); i++) if (values.get(i - 1) > values.get(i)) return false;
        int low = 0, high = values.size() - 1;
        for (int step = 0; step < actions.size(); step += 2) {
            var comparison = actions.get(step);
            if (comparison == null || comparison.index() == null || comparison.target() != null || low > high
                    || !"choose-middle".equals(comparison.action())) return false;
            int middle = comparison.index();
            if (middle != (low + high) / 2 && middle != (low + high + 1) / 2) return false;
            int value = values.get(middle);
            if (value == target) return step == actions.size() - 1;
            if (step + 1 == actions.size()) return true;
            var move = actions.get(step + 1);
            if (move == null || move.index() == null || move.target() != null) return false;
            if (value < target) {
                low = middle + 1;
                if (!matches(move, "move-left", low)) return false;
            } else {
                high = middle - 1;
                if (!matches(move, "move-right", high)) return false;
            }
        }
        return true;
    }

    public static boolean verifiesLinear(List<Integer> values, int target, List<GameplayActionRequest> actions) {
        int targetIndex = values.indexOf(target);
        if (targetIndex < 0 || actions.size() != targetIndex + 2) return false;
        for (int index = 0; index <= targetIndex; index++) {
            if (!matches(actions.get(index), "scan", index)) return false;
        }
        return matches(actions.get(actions.size() - 1), "claim", targetIndex);
    }

    public static boolean verifiesBinary(List<Integer> values, int target, List<GameplayActionRequest> actions) {
        int low = 0;
        int high = values.size() - 1;
        for (int step = 0; step < actions.size(); step += 2) {
            var comparison = actions.get(step);
            int middle = comparison.index();
            if (!"choose-middle".equals(comparison.action()) || low > high
                    || (middle != (low + high) / 2 && middle != (low + high + 1) / 2)) return false;
            int value = values.get(middle);
            if (value == target) return step == actions.size() - 1;
            if (step + 1 >= actions.size()) return false;
            var move = actions.get(step + 1);
            if (value < target) {
                low = middle + 1;
                if (!matches(move, "move-left", low)) return false;
            } else {
                high = middle - 1;
                if (!matches(move, "move-right", high)) return false;
            }
        }
        return false;
    }

    public static int minimumComparisons(int targetIndex, int low, int high) {
        int left = (low + high) / 2;
        int right = (low + high + 1) / 2;
        if (targetIndex == left || targetIndex == right) return 1;
        return 1 + Math.min(afterComparison(targetIndex, low, high, left),
                afterComparison(targetIndex, low, high, right));
    }

    private static int afterComparison(int target, int low, int high, int middle) {
        return target < middle ? minimumComparisons(target, low, middle - 1)
                : minimumComparisons(target, middle + 1, high);
    }

    private static boolean matches(GameplayActionRequest step, String action, int index) {
        return action.equals(step.action()) && step.index() == index;
    }
}
