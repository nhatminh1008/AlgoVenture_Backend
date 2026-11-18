package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;

import java.util.List;
import java.util.Set;

public final class CollectionTrace {
    private static final Set<String> LESSONS =
            Set.of("stack-push", "stack-pop", "stack-peek", "queue-enqueue", "queue-dequeue", "queue-peek");

    private CollectionTrace() {
    }

    public static boolean supports(String lessonId) {
        return singleOperation(lessonId) || CollectionMixedTrace.supports(lessonId);
    }

    public static boolean singleOperation(String lessonId) {
        return lessonId != null && LESSONS.contains(lessonId);
    }

    public static boolean supportsCustomInput(String lessonId) {
        return singleOperation(lessonId) && lessonId.startsWith("stack-");
    }

    public static boolean validatePrefix(String lessonId, int size, List<GameplayActionRequest> actions) {
        return validatePrefix(lessonId, size, actions, false);
    }

    public static boolean validatePrefix(String lessonId, int size, List<GameplayActionRequest> actions, boolean peekOnce) {
        if (!singleOperation(lessonId) || size < 1 || size > 127 || actions == null) return false;
        String operation = lessonId.substring(lessonId.indexOf('-') + 1);
        boolean stack = lessonId.startsWith("stack-"), peek = "peek".equals(operation);
        int steps = steps(size, peek, peekOnce);
        if (actions.size() > steps) return false;
        for (int step = 0; step < actions.size(); step++) {
            int card = peek ? step / 2 : step;
            int index = stack && !"push".equals(operation) ? size - card - 1 : card;
            String expected = peek && step % 2 == 1 ? (stack ? "pop" : "dequeue") : operation;
            var actual = actions.get(step);
            if (actual == null || actual.index() == null || actual.target() != null
                    || !expected.equals(actual.action()) || actual.index() != index) return false;
        }
        return true;
    }

    public static boolean verifies(String lessonId, int size, List<GameplayActionRequest> actions) {
        return verifies(lessonId, size, actions, false);
    }

    public static boolean verifies(String lessonId, int size, List<GameplayActionRequest> actions, boolean peekOnce) {
        return validatePrefix(lessonId, size, actions, peekOnce)
                && actions.size() == steps(size, lessonId.endsWith("-peek"), peekOnce);
    }

    private static int steps(int size, boolean peek, boolean peekOnce) {
        return peek ? (peekOnce ? 1 : size * 2 - 1) : size;
    }
}
