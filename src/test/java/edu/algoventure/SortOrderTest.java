package edu.algoventure;

import edu.algoventure.domain.game.SortOrder;
import edu.algoventure.domain.game.SortTrace;
import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.dto.request.GameplayActionRequest;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;

class SortOrderTest {
    @Test void anAlreadySortedGeneratedDeckIsMadeUnsortedWithoutChangingItsValues() {
        for (String direction : List.of("ascending", "descending")) {
            var sorted = "ascending".equals(direction) ? List.of(-3, 1, 4) : List.of(4, 1, -3);
            var generated = SortOrder.ensureUnsortedGeneratedInput(sorted, direction);
            assertFalse(SortOrder.alreadySorted(generated, direction));
            assertEquals(sorted.stream().sorted().toList(), generated.stream().sorted().toList());
        }
        assertTrue(SortOrder.alreadySorted(List.of(2, 2, 2), "random"));
        assertTrue(SortOrder.alreadySorted(List.of(3, 2, 1), "random"));
        assertFalse(SortOrder.alreadySorted(List.of(3, 1, 2), "random"));
    }

    @Test void descendingGesturesAndCompletionAreEvaluatedWithTheIssuedDirection() {
        var json=new com.fasterxml.jackson.databind.ObjectMapper();
        var evaluator=new edu.algoventure.service.impl.GameplayObservationEvaluator(json);
        var input=json.valueToTree(Map.of("input",List.of(3,1,2),"sortOrder","descending"));
        var selection=evaluator.start("selection",1,input,true);
        assertEquals(true,selection.evaluate(gesture("select",2,1)).get("correct"));
        var complete=new edu.algoventure.dto.request.GameplayEventRequest(); complete.setKind("completed");
        assertEquals(true,selection.evaluate(complete).get("completionVerified"));
        var insertion=evaluator.start("insertion",1,input,true);
        assertEquals(true,insertion.evaluate(gesture("lift",2,-1)).get("correct"));
        assertEquals(true,insertion.evaluate(gesture("shift",1,2)).get("correct"));
        assertEquals(true,insertion.evaluate(gesture("insert",2,1)).get("correct"));
        assertEquals(true,insertion.evaluate(complete).get("completionVerified"));
    }
    private edu.algoventure.dto.request.GameplayEventRequest gesture(String action,int id,int target) {
        var event=new edu.algoventure.dto.request.GameplayEventRequest();
        event.setKind("action"); event.setAction(action); event.setIndex(id); event.setTarget(target);
        return event;
    }
    @Test void fixedPoliciesAndAssignmentOverride() {
        assertEquals("descending", SortOrder.resolve("ascending", Map.of("sortOrder", "descending")));
        assertEquals("ascending", SortOrder.resolve("ascending", Map.of()));
        var counts = new java.util.HashMap<String, Integer>();
        for (int i = 0; i < 2000; i++) counts.merge(SortOrder.resolve("random"), 1, Integer::sum);
        assertTrue(counts.getOrDefault("ascending", 0) > 700);
        assertTrue(counts.getOrDefault("descending", 0) > 700);
        assertFalse(SortOrder.supports("binary"));
    }

    @Test void bubbleChecksBothDirectionsWithDuplicatesAndNegativeValues() {
        for (String order : List.of("ascending", "descending")) {
            var trace = new BubbleTrace(List.of(3, -2, 3, 1), order);
            int moves = 0;
            while (!trace.done() && moves++ < 100) assertTrue(trace.move(trace.items().get(trace.pair()).getId(), trace.pair() + 1));
            assertTrue(trace.done());
            var actual = trace.items().stream().map(BubbleTrace.Item::getValue).toList();
            assertEquals("ascending".equals(order) ? List.of(-2, 1, 3, 3) : List.of(3, 3, 1, -2), actual);
        }
    }

    @Test void descendingProofsAndPrefixesAreVerifiedAgainstTheirOrder() {
        var input = List.of(3, 1, 2);
        var selection = List.of(move("select", 2));
        assertTrue(SortTrace.verifies("selection", input, selection, "descending"));
        assertFalse(SortTrace.verifies("selection", input, selection, "ascending"));
        var insertion = List.of(move("lift", 2), move("shift", 1), move("insert", 2));
        assertTrue(SortTrace.verifies("insertion", input, insertion, "descending"));
        assertTrue(SortTrace.validatePrefix("insertion", input, insertion.subList(0, 2), "descending"));
        assertFalse(SortTrace.verifies("insertion", input, insertion, "ascending"));
        var merge = new ArrayList<>(List.of(group("split", 0, 1), group("split", 1, 2), group("split", 2, 2),
            group("split", 1, 3), group("split", 2, 4), group("merge", 2, 2), group("merge", 1, 2),
            group("merge", 0, 0), group("merge", 2, 0), group("merge", 1, 0)));
        assertTrue(SortTrace.verifies("merge", input, merge, "descending"));
        assertFalse(SortTrace.verifies("merge", input, merge, "ascending"));
        assertTrue(SortTrace.verifies("quick", input, List.of(move("pivot", 2), move("small", 1), move("large", 0)), "descending"));
    }
    private GameplayActionRequest move(String action, int id) { return new GameplayActionRequest(action, id); }
    private GameplayActionRequest group(String action, int id, int target) { return new GameplayActionRequest(action, id, target); }
}
