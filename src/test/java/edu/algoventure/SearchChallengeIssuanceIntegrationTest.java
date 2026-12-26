package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.SearchChallengeResponse;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.security.JwtTokenService;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.SearchChallengeService.SearchDeck;
import jakarta.persistence.EntityManager;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@Import(AccountGameProfileIntegrationTest.SqlConfiguration.class)
class SearchChallengeIssuanceIntegrationTest {
    @Autowired AccountService accounts;
    @Autowired JwtTokenService tokens;
    @Autowired GameChallengeRepository challenges;
    @Autowired AccountGameProfileIntegrationTest.SqlCapture sql;
    @Autowired MockMvc mvc;
    @Autowired EntityManager entityManager;
    @Autowired ObjectMapper json;

    @ParameterizedTest
    @ValueSource(strings = {"linear", "binary"})
    void authenticatedIssueInsertsTheReturnedDeckWithoutReadingTheNewId(String lesson) throws Exception {
        var player = player();
        var token = tokens.issueToken(player).getToken();
        entityManager.clear();
        sql.clear();
        var response = mvc.perform(post("/api/game/me/search-challenges").header("Authorization", "Bearer " + token)
                        .param("lessonId", lesson).param("difficulty", "easy"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        entityManager.flush();
        var statements = sql.statements().stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
        assertTrue(statements.stream().filter(s -> s.contains("from app_users")).count() <= 1,
                () -> "Issuance should reuse the authenticated account: " + statements);
        var firstChallengeStatement = statements.stream().filter(s -> s.contains("game_challenges")).findFirst().orElseThrow();
        assertTrue(firstChallengeStatement.contains("insert into game_challenges"), firstChallengeStatement);

        entityManager.clear();
        var deck = json.readValue(response.getContentAsByteArray(), SearchChallengeResponse.class);
        var row = challenges.findIssued(deck.clientAttemptId(), player.id(), lesson, null).orElseThrow();
        assertNotNull(row.getIssuedAt());
        assertNotNull(row.getResultConfig());
        assertEquals(deck.difficulty(), row.getDifficulty());
        assertEquals(deck.timeLimitSeconds(), row.getTimeLimitSeconds());
        assertEquals(new SearchDeck(deck.input(), deck.target()), json.readValue(row.getInputJson(), SearchDeck.class));
    }

    @Test
    void invalidOrWrongCaseDifficultyStillFailsBeforeIssuingAChallenge() throws Exception {
        var player = player();
        var token = tokens.issueToken(player).getToken();
        for (String value : new String[] {"EASY", " easy ", "novice", "easy,hard"}) {
            mvc.perform(post("/api/game/me/search-challenges").header("Authorization", "Bearer " + token)
                            .param("lessonId", "linear").param("difficulty", value))
                    .andExpect(status().isBadRequest());
        }
        assertFalse(challenges.existsByUserIdAndLessonIdAndAssignmentIdIsNull(player.id(), "linear"));
    }

    @Test
    void mismatchedTokenSubjectAndAccountIdStillPreventIssuance() throws Exception {
        var owner = player();
        var other = player();
        var mismatch = AccountResponse.builder().id(other.id()).email(owner.email()).name(owner.name())
                .role(owner.role()).status(owner.status()).authVersion(owner.getAuthVersion()).build();
        var token = tokens.issueToken(mismatch).getToken();
        mvc.perform(post("/api/game/me/search-challenges").header("Authorization", "Bearer " + token)
                        .param("lessonId", "linear").param("difficulty", "easy"))
                .andExpect(status().isUnauthorized());
        for (var id : new String[] {owner.id(), other.id()})
            assertFalse(challenges.existsByUserIdAndLessonIdAndAssignmentIdIsNull(id, "linear"));
    }

    private AccountResponse player() {
        var id = UUID.randomUUID().toString();
        accounts.create(id, id + "@example.test", "Search learner", "unused", UserRole.LEARNER, UserStatus.ACTIVE);
        return accounts.byId(id);
    }
}
