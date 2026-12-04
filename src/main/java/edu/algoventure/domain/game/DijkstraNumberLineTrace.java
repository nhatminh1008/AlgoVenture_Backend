package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

public final class DijkstraNumberLineTrace {
    private static final int START = 0;
    private static final int GOAL = 6;
    private static final int UNKNOWN = Integer.MAX_VALUE;

    private final GraphTrace.Board board;
    private final int[] distances = new int[GOAL + 1];
    private final int[] parents = new int[GOAL + 1];
    private final boolean[] settled = new boolean[GOAL + 1];
    private final Map<Integer, Integer> pending = new HashMap<>();
    private int current = -1;
    private int placed = -1;
    private int traceFrom = -1;

    public DijkstraNumberLineTrace(GraphTrace.Board board) {
        this.board = board;
        Arrays.fill(distances, UNKNOWN);
        Arrays.fill(parents, -1);
        distances[START] = 0;
    }

    public boolean finished() {
        return settled[GOAL] && (!Boolean.TRUE.equals(board.dijkstraTraceBack()) || traceFrom == START);
    }

    public boolean apply(GameplayActionRequest action) {
        int vertex = action.index();
        if (finished() || vertex < START || vertex > GOAL) return false;
        if ("drop-distance".equals(action.action())) return drop(vertex, action.target());
        if (action.target() != null) return false;
        return switch (action.action()) {
            case "settle" -> settle(vertex);
            case "update-distance" -> compare(vertex, true);
            case "keep-distance" -> compare(vertex, false);
            case "trace-parent" -> trace(vertex);
            default -> false;
        };
    }

    private boolean settle(int vertex) {
        if (settled[GOAL] || !pending.isEmpty() || settled[vertex] || distances[vertex] == UNKNOWN) return false;
        for (int other = START; other <= GOAL; other++) {
            if (!settled[other] && distances[other] < distances[vertex]) return false;
        }
        settled[vertex] = true;
        current = vertex;
        if (vertex == GOAL) {
            traceFrom = GOAL;
            return true;
        }
        for (var edge : board.edges()) {
            int neighbor = edge.other(vertex);
            if (neighbor >= START && !settled[neighbor]) pending.put(neighbor, edge.weight());
        }
        return true;
    }

    private boolean drop(int vertex, Integer distance) {
        Integer weight = pending.get(vertex);
        if (weight == null || distance == null) return false;
        boolean correct = distance == distances[current] + weight;
        placed = correct ? vertex : -1;
        return correct;
    }

    private boolean compare(int vertex, boolean update) {
        if (placed != vertex) return false;
        int trial = distances[current] + pending.get(vertex);
        if (update != (trial < distances[vertex])) return false;
        if (update) {
            distances[vertex] = trial;
            parents[vertex] = current;
        }
        pending.remove(vertex);
        placed = -1;
        return true;
    }

    private boolean trace(int vertex) {
        if (!settled[GOAL] || parents[traceFrom] != vertex) return false;
        traceFrom = vertex;
        return true;
    }
}
