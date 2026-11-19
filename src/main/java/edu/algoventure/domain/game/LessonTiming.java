package edu.algoventure.domain.game;

public final class LessonTiming {
    private static final int[] CUMULATIVE_PENALTY_PERCENT = {0, 5, 15, 35, 75, 155};

    private LessonTiming() {}

    public static int stars(long activeMs, long limitMs, int mistakes) {
        long charged = activeMs * 100 + limitMs * CUMULATIVE_PENALTY_PERCENT[Math.min(mistakes, 5)];
        if (charged >= limitMs * 100) return 0;
        if (charged <= limitMs * 20) return 3;
        return charged <= limitMs * 50 ? 2 : 1;
    }
}
