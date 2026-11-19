package edu.algoventure;

import edu.algoventure.domain.game.TreeTraversalTrace;
import edu.algoventure.dto.request.GameplayActionRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class TreeTraversalTraceTest {
    private static final Map<Integer, Integer> SPARSE = Map.of(0, 40, 1, 20, 2, 60, 3, 10, 6, 80, 13, 70);

    @ParameterizedTest
    @CsvSource({
        "preorder,0:1:3:2:6:13", "inorder,3:1:0:2:13:6", "postorder,3:1:13:6:2:0",
        "left-first,0:1:2:3:6:13", "right-first,0:2:1:6:3:13"
    })
    void replaysEachRuleOnASparseTreeAndAllowsRepeats(String rule, String slots) {
        var sequence = java.util.Arrays.stream(slots.split(":")).map(Integer::parseInt).toList();
        var plan = new TreeTraversalTrace.Round(SPARSE, rule);
        var board = new TreeTraversalTrace.Board(rule.endsWith("-first"), false, List.of(6, 6, 6),
                List.of(plan, plan, plan));
        var actions = new ArrayList<GameplayActionRequest>();
        for (int round = 0; round < 3; round++)
            for (int slot : sequence) actions.add(new GameplayActionRequest("visit", slot, round));
        assertTrue(TreeTraversalTrace.matches(board, actions, 0, true));
        assertTrue(TreeTraversalTrace.matches(board, actions.subList(0, 7), 0, false));
        var changed = new ArrayList<>(actions);
        java.util.Collections.swap(changed, 7, 8);
        assertFalse(TreeTraversalTrace.matches(board, changed, 0, true));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void everyDifficultySamplesSizeTopologyAndRule(boolean bfs) {
        List<Set<Integer>> sizes = List.of(new HashSet<>(), new HashSet<>(), new HashSet<>());
        List<Set<String>> rules = List.of(new HashSet<>(), new HashSet<>(), new HashSet<>());
        List<Set<Set<Integer>>> shapes = List.of(new HashSet<>(), new HashSet<>(), new HashSet<>());
        boolean repeated = false;
        for (int attempt = 0; attempt < 100; attempt++) {
            var board = TreeTraversalTrace.issue(bfs, true, true);
            var chosen = new HashSet<String>();
            for (int round = 0; round < 3; round++) {
                var plan = board.rounds().get(round);
                var nodes = plan.nodes();
                assertEquals(board.sizes().get(round).intValue(), nodes.size());
                assertTrue(TreeTraversalTrace.validSize(nodes.size(), round));
                assertTrue(nodes.keySet().containsAll(Set.of(0, 1, 2)));
                assertTrue(nodes.keySet().stream().allMatch(slot -> TreeTraversalTrace.validSlot(slot)
                        && (slot == 0 || nodes.containsKey((slot - 1) / 2))));
                sizes.get(round).add(nodes.size());
                shapes.get(round).add(nodes.keySet());
                rules.get(round).add(plan.order());
                if (!chosen.add(plan.order())) repeated = true;
            }
        }
        for (int round = 0; round < 3; round++) {
            assertEquals(3, sizes.get(round).size());
            assertEquals(bfs ? Set.of("left-first", "right-first") : Set.of("preorder", "inorder", "postorder"), rules.get(round));
            assertTrue(shapes.get(round).size() > 3);
        }
        assertTrue(repeated);
    }
}
