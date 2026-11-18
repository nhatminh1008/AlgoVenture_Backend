package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import edu.algoventure.service.impl.PracticeCatalogServiceImpl;
import java.util.List;
import org.junit.jupiter.api.Test;

class PracticeCatalogVersionTest {
    @Test void activeBankMatchesSupportedDomainAndLegacyExercisesRemainReadable() {
        var catalog = new PracticeCatalogServiceImpl();
        assertEquals(List.of("bubble-5-v2", "bubble-7-v2", "bubble-8-v2"),
                catalog.all().stream().map(row -> row.getId()).toList());
        for (var exercise : catalog.all()) {
            assertEquals(2, exercise.getVersion());
            assertEquals(exercise.getInput().size(), exercise.getInput().stream().distinct().count());
            assertTrue(List.of(5, 7, 8).contains(exercise.getInput().size()));
        }
        assertEquals(List.of(4, 1, 3, 2), catalog.get("bubble-short-v1").getInput());
        assertEquals(List.of(3, 1, 3, 2, 1), catalog.get("bubble-duplicates-v1").getInput());
        assertEquals(List.of(5, -2, 3, 0, -1, 4, 2), catalog.get("bubble-mixed-v1").getInput());
    }
}
