package edu.algoventure.domain.game;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.request.GameplayActionRequest;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

public record MatrixWalkGraph(List<Integer> slots, List<List<Integer>> links) {
    static MatrixWalkGraph create(int count, int columns, int round, Random random) {
        var slots = new ArrayList<>(IntStream.range(0, count).boxed().toList());
        do Collections.shuffle(slots, random);
        while (adjacentSlots(slots.getFirst(), slots.getLast(), columns));
        var edges = new ArrayList<List<Integer>>();
        for (int a = 0; a < count; a++)
            for (int b = a + 1; b < count; b++)
                if (adjacentSlots(slots.get(a), slots.get(b), columns)) edges.add(List.of(a, b));
        Collections.shuffle(edges, random);

        int leaf = random.nextInt(1, count - 1);
        var leafLink = edges.stream().filter(edge -> edge.contains(leaf)).findFirst().orElseThrow();
        int[] component = IntStream.range(0, count).toArray();
        var links = new ArrayList<List<Integer>>();
        var extras = new ArrayList<List<Integer>>();
        for (var edge : edges) {
            if (edge.contains(leaf) && !edge.equals(leafLink)) continue;
            int from = component[edge.getFirst()], to = component[edge.getLast()];
            if (from == to) { extras.add(edge); continue; }
            links.add(edge);
            for (int cell = 0; cell < count; cell++)
                if (component[cell] == to) component[cell] = from;
        }
        links.addAll(extras.subList(0, Math.min(extras.size(), round + 1)));
        return new MatrixWalkGraph(List.copyOf(slots), List.copyOf(links));
    }

    private static boolean adjacentSlots(int first, int second, int columns) {
        int from = Math.min(first, second), to = Math.max(first, second);
        return to - from == columns || to - from == 1 && to / columns == from / columns;
    }

    static List<List<Integer>> readNeighbors(JsonNode graph, int count, int columns) {
        var slotsNode = graph.path("slots");
        var linksNode = graph.path("links");
        if (!slotsNode.isArray() || slotsNode.size() != count || !linksNode.isArray() || linksNode.size() > 2 * count)
            throw new IllegalArgumentException();
        var slots = new ArrayList<Integer>();
        for (var slot : slotsNode) slots.add(cell(slot, count));
        if (new HashSet<>(slots).size() != count) throw new IllegalArgumentException();

        var neighbors = IntStream.range(0, count).mapToObj(i -> new ArrayList<Integer>()).toList();
        for (var edge : linksNode) {
            if (!edge.isArray() || edge.size() != 2) throw new IllegalArgumentException();
            int a = cell(edge.get(0), count), b = cell(edge.get(1), count);
            if (a >= b || neighbors.get(a).contains(b) || !adjacentSlots(slots.get(a), slots.get(b), columns))
                throw new IllegalArgumentException();
            neighbors.get(a).add(b);
            neighbors.get(b).add(a);
        }
        // From the current slot, consider up, right, down and left in that order.
        var offsets = List.of(-columns, 1, columns, -1);
        for (int cell = 0; cell < count; cell++) {
            int from = slots.get(cell);
            neighbors.get(cell).sort(Comparator.comparingInt(next -> offsets.indexOf(slots.get(next) - from)));
        }
        var reached = new HashSet<Integer>();
        var pending = new ArrayDeque<Integer>();
        reached.add(0);
        pending.add(0);
        while (!pending.isEmpty())
            for (int next : neighbors.get(pending.removeFirst()))
                if (reached.add(next)) pending.addLast(next);
        if (reached.size() != count) throw new IllegalArgumentException();
        return neighbors.stream().map(List::copyOf).toList();
    }

    private static int cell(JsonNode value, int count) {
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0 || value.intValue() >= count)
            throw new IllegalArgumentException();
        return value.intValue();
    }

    static MatrixTrace.Result replay(List<GameplayActionRequest> actions, List<List<Integer>> neighbors, boolean dfs) {
        int goal = neighbors.size() - 1;
        var queue = new ArrayDeque<Integer>();
        var branch = new ArrayDeque<Integer>();
        var visited = new boolean[neighbors.size()];
        var discovered = new boolean[neighbors.size()];
        queue.add(0);
        discovered[0] = true;
        for (var action : actions) {
            int cell = action.index();
            if (cell > goal || action.target() != null || visited[goal]) return MatrixTrace.INVALID;
            if (dfs && "backtrack".equals(action.action())) {
                if (branch.size() < 2 || branch.getLast() != cell ||
                        neighbors.get(cell).stream().anyMatch(next -> !visited[next])) return MatrixTrace.INVALID;
                branch.removeLast();
                continue;
            }
            if (!"select".equals(action.action()) || visited[cell]) return MatrixTrace.INVALID;
            if (dfs) {
                if (branch.isEmpty() ? cell != 0 : !neighbors.get(branch.getLast()).contains(cell))
                    return MatrixTrace.INVALID;
                branch.addLast(cell);
            } else {
                if (queue.isEmpty() || queue.removeFirst() != cell) return MatrixTrace.INVALID;
                if (cell != goal)
                    for (int next : neighbors.get(cell))
                        if (!discovered[next]) {
                            discovered[next] = true;
                            queue.addLast(next);
                        }
            }
            visited[cell] = true;
        }
        return new MatrixTrace.Result(true, visited[goal]);
    }
}
