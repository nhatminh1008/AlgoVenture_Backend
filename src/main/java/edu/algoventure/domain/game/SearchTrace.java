package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;

import java.util.List;

public final class SearchTrace {
    private SearchTrace() {
    }

    public static boolean validateLinearPrefix(List<Integer> values, int target, List<GameplayActionRequest> actions) {
        return values != null && actions != null && matchesLinear(values, target, actions, false);
    }

    public static boolean verifiesLinear(List<Integer> values, int target, List<GameplayActionRequest> actions) {
        return matchesLinear(values, target, actions, true);
    }

    private static boolean matchesLinear(List<Integer> values, int target, List<GameplayActionRequest> actions,
                                         boolean requireComplete) {
        int found = values.indexOf(target);
        int required = found + 2;
        if (found < 0 || actions.size() > required || requireComplete && actions.size() != required) return false;
        for (int i = 0; i < actions.size(); i++) {
            var action = actions.get(i);
            if (!requireComplete && !validPrefixStep(action)) return false;
            if (!matches(action, i <= found ? "scan" : "claim", i <= found ? i : found)) return false;
        }
        return true;
    }

    public static boolean validateBinaryPrefix(List<Integer> values, int target, List<GameplayActionRequest> actions) {
        if (values == null || values.isEmpty() || actions == null || !values.contains(target)) return false;
        for (int i = 1; i < values.size(); i++) if (values.get(i - 1) > values.get(i)) return false;
        return matchesBinary(values, target, actions, false);
    }

    public static boolean verifiesBinary(List<Integer> values, int target, List<GameplayActionRequest> actions) {
        return matchesBinary(values, target, actions, true);
    }

    private static boolean matchesBinary(List<Integer> values, int target, List<GameplayActionRequest> actions,
                                         boolean requireComplete) {
        int low = 0, high = values.size() - 1;
        for (int step = 0; step < actions.size(); step += 2) {
            var comparison = actions.get(step);
            if (!requireComplete && !validPrefixStep(comparison)) return false;
            int middle = comparison.index();
            if (low > high || !"choose-middle".equals(comparison.action())
                    || (middle != (low + high) / 2 && middle != (low + high + 1) / 2)) return false;
            int value = values.get(middle);
            if (value == target) return step == actions.size() - 1;
            if (step + 1 == actions.size()) return !requireComplete;
            var move = actions.get(step + 1);
            if (!requireComplete && !validPrefixStep(move)) return false;
            if (value < target) {
                low = middle + 1;
                if (!matches(move, "move-left", low)) return false;
            } else {
                high = middle - 1;
                if (!matches(move, "move-right", high)) return false;
            }
        }
        return !requireComplete;
    }

    private static boolean validPrefixStep(GameplayActionRequest action) {
        return action != null && action.index() != null && action.target() == null;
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
