package edu.algoventure;

import static org.junit.jupiter.api.Assertions.assertEquals;

import edu.algoventure.bootstrap.SeedData;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SeedDataIntegrationTest {
    @Autowired SeedData seed;
    @Autowired JdbcTemplate jdbc;

    @Test
    void repeatedStartPreservesEditsAndInvalidatesOnlyWhenAnEntryIsMissing() {
        jdbc.update("UPDATE algorithms SET config = ? WHERE id = 'bubble'", "{\"timeLimit\":72}");
        jdbc.update("UPDATE feature_toggles SET enabled = true WHERE id = 'adaptive'");
        jdbc.update("DELETE FROM feature_toggles WHERE id = 'offline'");
        var algorithmRevision = revision("algorithms");
        var featureRevision = revision("features");

        seed.run(null);
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM feature_toggles WHERE id = 'offline' AND NOT enabled", Integer.class));
        assertEquals(featureRevision + 1, revision("features"));
        seed.run(null);
        assertEquals(featureRevision + 1, revision("features"));
        assertEquals(algorithmRevision, revision("algorithms"));
        assertEquals("{\"timeLimit\":72}", jdbc.queryForObject("SELECT config FROM algorithms WHERE id = 'bubble'", String.class));
        assertEquals(Boolean.TRUE, jdbc.queryForObject("SELECT enabled FROM feature_toggles WHERE id = 'adaptive'", Boolean.class));
    }

    private long revision(String domain) {
        return jdbc.queryForObject("SELECT revision FROM shared_cache_versions WHERE domain = ?", Long.class, domain);
    }
}
