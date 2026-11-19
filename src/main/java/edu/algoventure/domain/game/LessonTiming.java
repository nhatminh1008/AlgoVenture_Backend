package edu.algoventure.domain.game;

public final class LessonTiming {
    private static final int[] CUMULATIVE_PENALTY_PERCENT = {0, 5, 15, 35, 75, 155};

    private LessonTiming() {}


    public static int score(long activeMs, int limitSeconds, int mistakes) {
        long limitMs = limitSeconds * 1000L;
        long charged = activeMs * 100 + limitMs * CUMULATIVE_PENALTY_PERCENT[Math.min(mistakes, 5)];
        long remaining = limitMs * 100 - charged;
        if (remaining <= 0) return -1;
        long remainingSeconds = (remaining + 99_999) / 100_000;
        return (int) Math.min(1000, remainingSeconds * 1000 / limitSeconds);
    }

    public static int starsForScore(int score) {
        if (score < 0) return 0;
        if (score >= 800) return 3;
        return score >= 500 ? 2 : 1;
    }

    public static int stars(long activeMs, long limitMs, int mistakes) {
        long charged = activeMs * 100 + limitMs * CUMULATIVE_PENALTY_PERCENT[Math.min(mistakes, 5)];
        if (charged >= limitMs * 100) return 0;
        if (charged <= limitMs * 20) return 3;
        return charged <= limitMs * 50 ? 2 : 1;
    }
}
