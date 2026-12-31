package edu.algoventure.service;

/** A fractional grade refines the original percentage only if it rounds back
 * to that percentage. Never infer a replacement grade from the answer key. */
public final class QuizReceipt {
    private QuizReceipt() {}

    public static boolean consistent(Integer earned, Integer maximum, int recorded) {
        return earned != null && maximum != null && maximum > 0 && earned >= 0 && earned <= maximum
                && Math.round(earned * 100.0 / maximum) == recorded;
    }
}
