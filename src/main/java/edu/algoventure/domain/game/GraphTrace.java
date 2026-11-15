package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class GraphTrace {
    private static final Set<String> LESSONS = Set.of("graph-basics", "bfs", "dfs", "dijkstra");
    private static final String FULL = "AB AC BD BE CE CF DE EG FG";

    public record Edge(int from, int to, int weight) {
        int other(int vertex) {
            if (from == vertex) return to;
            return to == vertex ? from : -1;
        }

        int code() {
            return to * (to - 1) / 2 + from;
        }
    }

    public record Board(List<Edge> edges, int budget) {
    }

    private GraphTrace() {
    }

    public static boolean supports(String lessonId) {
        return LESSONS.contains(lessonId);
    }

    public static Board board(String lessonId, int level) {
        return switch (lessonId) {
            case "graph-basics" -> switch (level) {
                case 0 -> parseBoard("AB2 AC6 AD6 AE9 BC2 BD3 BE7 CD1 CE6 DE4", 10);
                case 1 -> parseBoard("AB2 AC6 AD7 AE8 AF9 BC2 BD3 BE6 BF8 CD5 CE2 CF7 DE4 DF2 EF3", 12);
                default ->
                        parseBoard("AB3 AC2 AD7 AE9 AF8 AG12 BC5 BD3 BE4 BF9 BG8 CD7 CE2 CF3 CG9 DE2 DF5 DG6 EF4 EG3 FG2", 14);
            };
            case "bfs" -> parseBoard(level == 0 ? "AB AC BD" : level == 1 ? "AB AC BE CE EG" : FULL, 0);
            case "dfs" -> parseBoard(level == 0 ? "AB BD DE" : level == 1 ? "AB AC BD CF" : FULL, 0);
            case "dijkstra" -> parseBoard(level == 0 ? "AB6 AC2 BC1 CE2 BE6 BG9 EG2" :
                    level == 1 ? "AB4 AC2 BE1 CE5 EG3" : "AG12 AB4 AC2 BD3 BE1 CE5 CF4 DE2 EG5 FG1", 0);
            default -> throw new IllegalArgumentException("Unsupported graph lesson");
        };
    }

    private static Board parseBoard(String layout, int budget) {
        var edges = Arrays.stream(layout.split(" ")).map(edge -> new Edge(edge.charAt(0) - 'A',
                edge.charAt(1) - 'A', edge.length() == 2 ? 1 : Integer.parseInt(edge.substring(2)))).toList();
        return new Board(edges, budget);
    }

    public static boolean verifies(String lessonId, Board board, List<GameplayActionRequest> actions) {
        if (actions == null || actions.isEmpty()) return false;
        return switch (lessonId) {
            case "graph-basics" -> roads(board, actions);
            case "bfs", "dfs" -> traversal(board, actions, "dfs".equals(lessonId));
            case "dijkstra" -> shortestPath(board, actions);
            default -> false;
        };
    }

    public static boolean validatePrefix(String lessonId, Board board, List<GameplayActionRequest> actions) {
        if (!supports(lessonId) || board == null || board.edges() == null || board.edges().isEmpty()
                || actions == null || actions.stream().anyMatch(a -> a == null || a.index() == null
                || a.index() < 0 || a.target() != null)) return false;
        try {
            return switch (lessonId) {
                case "graph-basics" -> roads(board, actions, false);
                case "bfs", "dfs" -> traversal(board, actions, "dfs".equals(lessonId), false);
                case "dijkstra" -> shortestPath(board, actions, false);
                default -> false;
            };
        } catch (IndexOutOfBoundsException | IllegalArgumentException invalid) {
            return false;
        }
    }

    private static int vertices(Board board) {
        var seen = new HashSet<Integer>();
        for (var edge : board.edges()) {
            seen.add(edge.from());
            seen.add(edge.to());
        }
        return seen.size();
    }

    private static boolean roads(Board board, List<GameplayActionRequest> actions) {
        return roads(board, actions, true);
    }

    private static boolean roads(Board board, List<GameplayActionRequest> actions, boolean requireComplete) {
        var selected = new ArrayList<Edge>();
        int cost = 0;
        for (var action : actions) {
            if (!"build".equals(action.action())) return false;
            var edge = board.edges().stream().filter(option -> option.code() == action.index()).findFirst().orElse(null);
            if (edge == null || selected.contains(edge)) return false;
            cost += edge.weight();
            if (cost > board.budget()) return false;
            selected.add(edge);
        }
        var reached = new HashSet<Integer>();
        var pending = new ArrayDeque<Integer>();
        reached.add(0);
        pending.add(0);
        while (!pending.isEmpty()) {
            int at = pending.remove();
            for (var edge : selected) {
                int next = edge.other(at);
                if (next >= 0 && reached.add(next)) pending.add(next);
            }
        }
        return !requireComplete || reached.size() == vertices(board);
    }

    private static boolean traversal(Board board, List<GameplayActionRequest> actions, boolean depthFirst) {
        return traversal(board, actions, depthFirst, true);
    }

    private static boolean traversal(Board board, List<GameplayActionRequest> actions, boolean depthFirst, boolean requireComplete) {
        if (actions.size() > vertices(board) || requireComplete && actions.size() != vertices(board)) return false;
        var visited = new HashSet<Integer>();
        var pending = new ArrayDeque<Integer>();
        pending.add(0);
        for (var action : actions) {
            if (!"visit".equals(action.action()) || pending.isEmpty()) return false;
            int at = depthFirst ? pending.removeLast() : pending.removeFirst();
            if (action.index() != at || !visited.add(at)) return false;
            var neighbors = board.edges().stream().map(edge -> edge.other(at))
                    .filter(next -> next >= 0 && !visited.contains(next)).toList();
            if (depthFirst) {
                pending.removeAll(neighbors);
                for (int next : neighbors.reversed()) pending.addLast(next);
            } else {
                for (int next : neighbors) if (!pending.contains(next)) pending.addLast(next);
            }
        }
        return true;
    }

    private static boolean shortestPath(Board board, List<GameplayActionRequest> actions) {
        return shortestPath(board, actions, true);
    }

    private static boolean shortestPath(Board board, List<GameplayActionRequest> actions, boolean requireComplete) {
        final int unreachable = Integer.MAX_VALUE;
        final int target = 'G' - 'A';
        int[] distances = new int[7];
        Arrays.fill(distances, unreachable);
        distances[0] = 0;
        boolean[] settled = new boolean[7];
        for (int step = 0; step < actions.size(); step++) {
            var action = actions.get(step);
            int at = action.index();
            if (!"settle".equals(action.action()) || at < 0 || at >= settled.length
                    || settled[at] || distances[at] == unreachable) return false;
            for (int other = 0; other < distances.length; other++) {
                if (!settled[other] && distances[other] < distances[at]) return false;
            }
            if (at == target) return step == actions.size() - 1;
            settled[at] = true;
            for (var edge : board.edges()) {
                int next = edge.other(at);
                if (next >= 0 && !settled[next]) {
                    distances[next] = Math.min(distances[next], distances[at] + edge.weight());
                }
            }
        }
        return !requireComplete;
    }
}
