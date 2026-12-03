package edu.algoventure.domain.game.bubble;

import java.util.List;
import java.util.Locale;

/** A recent, observed Bubble swap problem. This is a choice of practice context, not a mastery estimate. */
public enum BubblePracticeFocus {
    LEFT, RIGHT;

    private static final int RECENT_RESPONSES = 24;

    public record Response(BubblePracticeFocus side, boolean correct) {}

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static BubblePracticeFocus forBoard(BubbleTrace.Snapshot board) {
        int n = board.getItems().size(), pair = board.getPair(), end = board.getEnd();
        if (n != 5 && n != 7 && n != 8 || pair < 0 || pair >= end || end >= n
                || board.getPass() < 1 || board.getPass() >= n) return null;
        var values = board.getItems().stream().map(BubbleTrace.Item::getValue).toList();
        if (values.stream().anyMatch(value -> value < -99 || value > 99)
                || values.stream().distinct().count() != n || values.get(pair) <= values.get(pair + 1)) return null;
        return 2 * pair <= end ? LEFT : RIGHT;
    }

    public static BubblePracticeFocus fromRecent(List<Response> responses) {
        int[] observations = new int[values().length], errors = new int[values().length];
        for (var response : responses.subList(Math.max(0, responses.size() - RECENT_RESPONSES), responses.size())) {
            int side = response.side().ordinal();
            observations[side]++;
            if (!response.correct()) errors[side]++;
        }
        boolean left = qualifies(errors[0], observations[0]), right = qualifies(errors[1], observations[1]);
        if (!left && !right) return null;
        if (!left) return RIGHT;
        if (!right) return LEFT;
        // Compare error rates without rounding. Keep the normal ranking if evidence is tied.
        int difference = errors[0] * observations[1] - errors[1] * observations[0];
        return difference > 0 ? LEFT : difference < 0 ? RIGHT : null;
    }

    private static boolean qualifies(int errors, int observations) {
        return errors >= 2 && errors * 3 >= observations;
    }
}
