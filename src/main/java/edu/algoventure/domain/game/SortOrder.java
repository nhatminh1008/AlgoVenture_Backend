package edu.algoventure.domain.game;

import com.fasterxml.jackson.databind.JsonNode;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A policy belongs to a lesson; a resolved order belongs to one immutable challenge. */
public final class SortOrder {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> LESSONS = Set.of("bubble", "selection", "insertion", "merge", "quick");
    private SortOrder() {}
    public static boolean supports(String lesson) { return LESSONS.contains(lesson); }
    public static String resolve(String policy) {
        return "ascending".equals(policy) || "descending".equals(policy) ? policy
                : RANDOM.nextBoolean() ? "ascending" : "descending";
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
}
