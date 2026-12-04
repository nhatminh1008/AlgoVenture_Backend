package edu.algoventure.repository;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

public final class LogSearch {
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final String VIETNAMESE_LETTERS =
            "àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ";
    public static final String ASCII_LETTERS = fold(VIETNAMESE_LETTERS).repeat(2);
    public static final String TRANSLATE_FROM = VIETNAMESE_LETTERS + VIETNAMESE_LETTERS.toUpperCase(Locale.ROOT)
            + "\u0300\u0301\u0302\u0303\u0306\u0309\u031b\u0323";

    private LogSearch() {}

    public static String fold(String value) {
        if (value == null) return "";
        String lower = value.strip().toLowerCase(Locale.ROOT);
        return MARKS.matcher(Normalizer.normalize(lower, Normalizer.Form.NFD)).replaceAll("").replace('đ', 'd');
    }
}
