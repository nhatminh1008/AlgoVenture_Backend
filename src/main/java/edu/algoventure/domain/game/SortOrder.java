package edu.algoventure.domain.game;

import com.fasterxml.jackson.databind.JsonNode;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A policy belongs to a lesson; a resolved order belongs to one immutable challenge. */
public final class SortOrder {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> LESSONS = Set.of("bubble", "selection", "insertion", "merge", "quick");
    private SortOrder() {}
    public static boolean supports(String lesson) { return LESSONS.contains(lesson); }
    public static Set<String> lessons() { return LESSONS; }
    public static String policy(String order) {
        return "ascending".equals(order) || "descending".equals(order) ? order : "random";
    }
    public static String resolve(String policy) {
        var normalized = policy(policy);
        return "random".equals(normalized) ? (RANDOM.nextBoolean() ? "ascending" : "descending") : normalized;
    }
    public static String resolve(String policy, Map<?, ?> assignment) {
        return resolve(assignment != null && assignment.get("sortOrder") instanceof String order ? order : policy);
    }
    public static String issued(JsonNode deck) { return deck.path("sortOrder").asText("ascending"); }
    public static List<Integer> values(JsonNode deck) {
        var array = deck.isArray() ? deck : deck.path("input");
        return java.util.stream.StreamSupport.stream(array.spliterator(), false).map(JsonNode::asInt).toList();
    }
    public static List<Integer> normalize(List<Integer> input, String order) {
        return input != null && "descending".equals(order) ? input.stream().map(value -> -value).toList() : input;
    }

    public static boolean alreadySorted(List<Integer> input, String order) {
        boolean ascending = true;
        boolean descending = true;
        for (int i = 1; i < input.size(); i++) {
            int comparison = Integer.compare(input.get(i - 1), input.get(i));
            if (comparison > 0) ascending = false;
            if (comparison < 0) descending = false;
        }
        return switch (policy(order)) {
            case "ascending" -> ascending;
            case "descending" -> descending;
            default -> ascending || descending;
        };
    }

    // Generated decks contain distinct values, so swapping the ends breaks an already sorted order.
    public static List<Integer> ensureUnsortedGeneratedInput(List<Integer> input, String resolvedOrder) {
        if (!alreadySorted(input, resolvedOrder)) return input;
        var deck = new ArrayList<>(input);
        Collections.swap(deck, 0, deck.size() - 1);
        return deck;
    }
}
