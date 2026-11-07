package edu.algoventure.service;

import java.util.List;
import java.util.Map;
import org.springframework.security.core.Authentication;
import static edu.algoventure.dto.GameDtos.*;

public interface GameService {
    String user(Authentication auth);
    Object state(Authentication auth);
    Map<String, Object> state(String uid);
    Object profile(Authentication auth, Profile v);
    Object issueBubbleChallenge(Authentication auth, String assignmentId);
    Object complete(Authentication auth, Completion v);
    Object curriculum();
    Object leaderboard(Authentication auth, String period);
    static List<String> prerequisites(String lesson) {
        for (var route : List.of(
                List.of("bubble", "selection", "insertion", "merge", "quick"),
                List.of("linear", "binary"),
                List.of("linked-list", "linked-traversal", "linked-search", "linked-insertion", "linked-deletion", "linked-reversal"),
                List.of("tree-basics", "tree-dfs", "tree-bfs", "bst-search", "bst-insert", "bst-delete"),
                List.of("graph-basics", "bfs", "dfs", "dijkstra"))) {
            int index = route.indexOf(lesson);
            if (index >= 0) return route.subList(0, index);
        }
        return List.of();
    }
}
