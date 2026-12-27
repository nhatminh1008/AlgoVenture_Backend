package edu.algoventure.service.impl;

import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.repository.GameStateReadRepository.Overview;
import edu.algoventure.service.GuestBubbleTransferService;
import edu.algoventure.service.CatalogService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
//tính bài nào, chủ đề nào và mức độ khó nào đã mở
@Service
public class TopicEntryService {
    private final JdbcClient jdbc;
    private final String proofs;
    private final AcceptedAttemptRepository accepted;
    private final GuestBubbleTransferService guestBubble;
    private final Map<String, List<String>> curriculum = new LinkedHashMap<>();
    private record Requirements(long revision, Map<String, List<String>> rules) {}
    private volatile Requirements published;

    public TopicEntryService(JdbcClient jdbc, CatalogService catalog, AcceptedAttemptRepository accepted,
                             GuestBubbleTransferService guestBubble, @Value("classpath:topic-entry-proofs.sql") Resource proofs) throws IOException {
        this.jdbc = jdbc;
        this.accepted = accepted;
        this.guestBubble = guestBubble;
        this.proofs = proofs.getContentAsString(StandardCharsets.UTF_8);
        for (var topic : catalog.topics()) {
            var lessons = new ArrayList<String>();
            topic.path("lessons").forEach(row -> lessons.add(row.get(0).asText()));
            curriculum.put(topic.path("id").asText(), List.copyOf(lessons));
        }
    }

    record Entries(List<String> passedLessons, List<String> unlockedLessons, List<String> unlockedTopics,
                   Map<String, List<String>> passedDifficulties, String newLesson, String newTopic,
                   java.util.Set<String> completedLessons) {}

    private record Proof(String lesson, String attempt, String challenge, Instant at, String difficulty) {
        private static final Comparator<Proof> ORDER = Comparator.comparing(Proof::at)
                .thenComparing(Proof::attempt).thenComparing(Proof::challenge);

        boolean owns(String id) { return id != null && (id.equals(attempt) || id.equals(challenge)); }

        static Proof latest(Proof left, Proof right) {
            if (left == null) return right;
            if (right == null) return left;
            return ORDER.compare(left, right) >= 0 ? left : right;
        }
    }

    private List<Proof> loadProofs(String userId) {
        return jdbc.sql(proofs).param("userId", userId).param("selectable", LessonConfiguration.DIFFICULTY_PRESETS)
                .query((r, i) -> new Proof(r.getString(1), r.getString(2), r.getString(3), r.getTimestamp(4).toInstant(), r.getString(5)))
                .list();
    }

    boolean canSelectDifficulty(String userId, String lessonId, GameDifficulty requested,
                                GameDifficulty initiallyOpen, Entries snapshot) {
        if (requested.ordinal() <= initiallyOpen.ordinal()) return true;
        // Suggestions already loaded this player's proofs. Issuance always reads them afresh,
        // without rebuilding the map's prerequisites, publication rules and completion dates.
        var wins = new HashSet<String>();
        if (snapshot != null) {
            wins.addAll(snapshot.passedDifficulties().getOrDefault(lessonId, List.of()));
        } else {
            for (var proof : loadProofs(userId)) {
                if (lessonId.equals(proof.lesson())) wins.add(proof.difficulty());
            }
        }
        if ("bubble".equals(lessonId)) {
            if (snapshot == null) guestBubble.find(userId).ifPresent(transfer -> wins.addAll(transfer.difficulties()));
            wins.addAll(accepted.findCompletedBubbleDifficulties(userId));
        }
        var levels = GameDifficulty.values();
        for (int level = initiallyOpen.ordinal(); level < requested.ordinal(); level++)
            if (!wins.contains(levels[level].value())) return false;
        return true;
    }

    boolean canAccess(String userId, String lessonId) {
        return entries(userId, null).unlockedLessons().contains(lessonId);
    }

    Entries entries(String userId, String attempt) {
        return entries(userId, attempt, null, null);
    }

    Entries entries(String userId, String attempt, GuestBubbleTransferService.Transfer guest,
                    Overview overview) {
        boolean hasProofSources = overview == null || overview.isPracticeRecorded()
                || overview.isLogRecorded() || overview.isScoreRecorded();
        var passed = new LinkedHashMap<String, Proof>();
        var passedDifficulties = new LinkedHashMap<String, List<String>>();
        if (hasProofSources) loadProofs(userId).forEach(proof -> {
            if ("easy".equals(proof.difficulty())) passed.put(proof.lesson(), proof);
            if (LessonConfiguration.DIFFICULTY_PRESETS.contains(proof.lesson()))
                passedDifficulties.computeIfAbsent(proof.lesson(), ignored -> new ArrayList<>()).add(proof.difficulty());
        });
        var state = accessState(userId, guest, overview);
        var transfer = state.guest();
        var guestDifficulties = transfer == null ? List.<String>of() : transfer.difficulties();
        for (String difficulty : guestDifficulties) {
            var bubbleDifficulties = passedDifficulties.computeIfAbsent("bubble", ignored -> new ArrayList<>());
            if (!bubbleDifficulties.contains(difficulty)) bubbleDifficulties.add(difficulty);
        }
        var easyPassed = new HashSet<>(passed.keySet());
        boolean transferredEasy = transfer != null && transfer.passedEasy();
        if (transferredEasy) {
            easyPassed.add("bubble");
            // The transfer already opened the next lesson, so a later Bubble win cannot claim that unlock.
            passed.remove("bubble");
        }
        var requirements = publishedLessons(state.revision());
        var completed = state.completed();
        var satisfiedPrerequisites = new HashSet<>(completed.keySet());
        if (transferredEasy) satisfiedPrerequisites.add("bubble");
        var passedLessons = new ArrayList<String>();
        var unlockedLessons = new ArrayList<String>();
        var unlockedTopics = new ArrayList<String>();
        String nextLesson = null, nextTopic = null;
        boolean open = true;
        boolean firstGroup = true;
        Proof entry = null;

        for (var group : curriculum.entrySet()) {
            group.getValue().stream().filter(easyPassed::contains).forEach(passedLessons::add);
            var playable = group.getValue().stream().filter(requirements::containsKey).toList();
            if (playable.isEmpty()) continue;
            if (open && !firstGroup) unlockedTopics.add(group.getKey());
            firstGroup = false;
            Proof lastInGroup = entry;
            boolean allPassed = true;
            for (int i = 0; i < playable.size(); i++) {
                String id = playable.get(i);
                Proof win = passed.get(id);
                Proof previous = i == 0 ? null : passed.get(playable.get(i - 1));
                boolean access = open && (i == 0 || easyPassed.contains(playable.get(i - 1)));
                boolean prerequisitesMet = requirements.get(id).stream().allMatch(satisfiedPrerequisites::contains);
                if (prerequisitesMet && (access || win != null || completed.containsKey(id))) unlockedLessons.add(id);

                Proof owner = Proof.latest(entry, previous);
                if (access && prerequisitesMet && owner != null && owner.owns(attempt)) {
                    if (i == 0 && nextTopic == null) {
                        nextTopic = group.getKey();
                        nextLesson = id;
                    } else if (nextLesson == null && (win == null || Proof.ORDER.compare(win, owner) > 0)
                            && (completed.get(id) == null || completed.get(id).isAfter(owner.at()))) {
                        nextLesson = id;
                    }
                }
                allPassed &= easyPassed.contains(id);
                lastInGroup = Proof.latest(lastInGroup, win);
            }
            // Later topics cannot be entered through an out-of-order win. Keep historical proofs for replay.
            open &= allPassed;
            entry = lastInGroup;
        }
        return new Entries(passedLessons, unlockedLessons, unlockedTopics, passedDifficulties, nextLesson, nextTopic,
                java.util.Set.copyOf(satisfiedPrerequisites));
    }

    public java.util.Set<String> publishedLessonIds() {
        return publishedLessons(null).keySet();
    }

    private Map<String, List<String>> publishedLessons(Long overviewRevision) {
        // Both the terminal log and the completion response need these public prerequisites.
        // Read the V49 revision on each request, but avoid parsing every lesson's JSON again.
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return loadPublishedLessons();
        long revision = overviewRevision == null ? catalogRevision() : overviewRevision;
        var current = published;
        if (current != null && current.revision() == revision) return current.rules();
        var rules = loadPublishedLessons();
        if (revision == catalogRevision()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { published = new Requirements(revision, rules); }
            });
        }
        return rules;
    }

    private long catalogRevision() {
        return jdbc.sql("select revision from shared_cache_versions where domain='algorithms'")
                .query(Long.class).single();
    }

    private Map<String, List<String>> loadPublishedLessons() {
        var rules = new LinkedHashMap<String, List<String>>();
        jdbc.sql("""
                select id, array(select jsonb_array_elements_text(coalesce(nullif(config::jsonb->'prerequisites','null'::jsonb),'[]'::jsonb)))
                from algorithms where status='Published'
                """).query((r, i) -> Map.entry(r.getString(1), List.of((String[]) r.getArray(2).getArray())))
                .list().forEach(row -> rules.put(row.getKey(), row.getValue()));
        return Map.copyOf(rules);
    }

    private record AccessState(GuestBubbleTransferService.Transfer guest, long revision, Map<String, Instant> completed) {}

    private static final String AWARDS = """
                select lesson_id,case when lesson_id like 'linked-%' then max(completed_at) else min(completed_at) end
                from completion_records where user_id=:userId and assignment_id is null and award_recorded
                  and (lesson_id not like 'linked-%' or stage in (1,2,3))
                group by lesson_id having lesson_id not like 'linked-%' or count(distinct stage)=3
                """;

    // A terminal log has no profile overview. Return the catalog revision even without awards or a guest trial.
    private static final String ACCESS = """
            select a.*, v.revision, g.trial_id, g.completed_levels
            from shared_cache_versions v
            left join guest_bubble_transfers g on g.user_id=:userId
            left join (%s) a on true
            where v.domain='algorithms'
            """.formatted(AWARDS);

    private AccessState accessState(String userId, GuestBubbleTransferService.Transfer guest, Overview overview) {
        if (overview != null && !overview.isAwardRecorded())
            return new AccessState(guest, overview.getRulesRevision(), Map.of());
        return jdbc.sql(overview == null ? ACCESS : AWARDS).param("userId", userId).query(rows -> {
            var completed = new LinkedHashMap<String, Instant>();
            AccessState state = overview == null ? null : new AccessState(guest, overview.getRulesRevision(), completed);
            while (rows.next()) {
                if (state == null) {
                    var trial = rows.getObject("trial_id", UUID.class);
                    var transfer = trial == null ? null : new GuestBubbleTransferService.Transfer(trial, rows.getInt("completed_levels"));
                    state = new AccessState(transfer, rows.getLong("revision"), completed);
                }
                if (rows.getString(1) != null) completed.put(rows.getString(1), rows.getTimestamp(2).toInstant());
            }
            if (completed.containsKey("tree-traversal")) {
                completed.putIfAbsent("tree-bfs", completed.get("tree-traversal"));
                completed.putIfAbsent("tree-dfs", completed.get("tree-traversal"));
            }
            return java.util.Objects.requireNonNull(state, "Missing algorithms revision");
        });
    }
}
