package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.cache.VersionedCache;
import edu.algoventure.enums.AlgorithmDifficulty;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.model.Algorithm;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.service.GuestBubbleTransferService;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MapDifficultyAccessTest {
    private final CatalogServiceImpl catalog = new CatalogServiceImpl(new ObjectMapper(),
            mock(AlgorithmRepository.class), mock(VersionedCache.class));

    MapDifficultyAccessTest() throws IOException {}

    @Test
    void currentLessonIdsMatchTheFileIndependentlyOfPublication() {
        for (var topic : catalog.topics())
            for (var lesson : topic.path("lessons")) assertTrue(catalog.isCurrent(lesson.get(0).asText()));
        assertFalse(catalog.isCurrent("tree-traversal"));
        assertFalse(catalog.isCurrent("array"));
        assertFalse(catalog.isCurrent(null));
    }

    @Test
    void recommendationsReuseProofsAndKeepLegacyBubbleReceiptsSeparate() throws IOException {
        var jdbc = mock(JdbcClient.class);
        var receipts = mock(AcceptedAttemptRepository.class);
        var guest = mock(GuestBubbleTransferService.class);
        var access = new MapDifficultyAccess(new TopicEntryService(jdbc, catalog, receipts, guest,
                new ClassPathResource("topic-entry-proofs.sql")));
        var snapshot = new TopicEntryService.Entries(List.of(), List.of(), List.of(),
                Map.of("linear", List.of("easy"), "bubble", List.of("easy")), null, null, Set.of());

        assertTrue(access.allows("player", lesson("linear"), GameDifficulty.MEDIUM, snapshot));
        assertFalse(access.allows("player", lesson("linear"), GameDifficulty.HARD, snapshot));
        assertFalse(access.allows("player", lesson("binary"), GameDifficulty.MEDIUM, snapshot));
        verifyNoInteractions(jdbc, guest, receipts);

        when(receipts.findCompletedBubbleDifficulties("player")).thenReturn(List.of("medium"));
        assertTrue(access.allows("player", lesson("bubble"), GameDifficulty.HARD, snapshot));
        assertEquals(List.of("easy"), snapshot.passedDifficulties().get("bubble"));
        verifyNoInteractions(jdbc, guest);
    }

    private static Algorithm lesson(String id) {
        return new Algorithm(id, "array", id, AlgorithmDifficulty.EASY, AlgorithmStatus.PUBLISHED, "{}");
    }
}
