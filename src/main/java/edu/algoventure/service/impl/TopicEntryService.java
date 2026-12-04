package edu.algoventure.service.impl;

import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.repository.AcceptedAttemptRepository;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class TopicEntryService {
    private final JdbcClient jdbc;
    private final String proofs;
    private final AcceptedAttemptRepository accepted;
    private final GuestBubbleTransferService guestBubble;
    private final Map<String, List<String>> curriculum = new LinkedHashMap<>();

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

    public boolean canSelectDifficulty(String userId, String lessonId, GameDifficulty requested, GameDifficulty initiallyOpen) {
        if (requested.ordinal() <= initiallyOpen.ordinal()) return true;
        var wins = new ArrayList<>(entries(userId, null).passedDifficulties().getOrDefault(lessonId, List.of()));
        if ("bubble".equals(lessonId))
            wins.addAll(accepted.findCompletedBubbleDifficulties(userId));
        if (wins.stream().map(GameDifficulty::fromValue)
                .anyMatch(passed -> passed.ordinal() >= requested.ordinal() - 1)) return true;
        // Bubble Easy also records a lesson completion. Match the state API's legacy-Hard rule,
        // so that an Easy win (including a transferred guest trial) only opens Medium.
        return completedAt(userId).containsKey(lessonId) && (!"bubble".equals(lessonId)
                || wins.stream().noneMatch(level -> level.equals("easy") || level.equals("hard")));
    }

    boolean canAccess(String userId, String lessonId) {
        return entries(userId, null).unlockedLessons().contains(lessonId);
    }

    Entries entries(String userId, String attempt) {
        var passed = new LinkedHashMap<String, Proof>();
        var passedDifficulties = new LinkedHashMap<String, List<String>>();
        jdbc.sql(proofs).param("userId", userId).param("selectable", LessonConfiguration.DIFFICULTY_PRESETS)
                .query((r, i) -> new Proof(r.getString(1), r.getString(2), r.getString(3), r.getTimestamp(4).toInstant(), r.getString(5)))
                .list().forEach(proof -> {
                    if ("easy".equals(proof.difficulty())) passed.put(proof.lesson(), proof);
                    if (LessonConfiguration.DIFFICULTY_PRESETS.contains(proof.lesson()))
                        passedDifficulties.computeIfAbsent(proof.lesson(), ignored -> new ArrayList<>()).add(proof.difficulty());
                });
        var guestDifficulties = guestBubble.find(userId).map(GuestBubbleTransferService.Transfer::difficulties).orElse(List.of());
        for (String difficulty : guestDifficulties) {
            var bubbleDifficulties = passedDifficulties.computeIfAbsent("bubble", ignored -> new ArrayList<>());
            if (!bubbleDifficulties.contains(difficulty)) bubbleDifficulties.add(difficulty);
        }
        var easyPassed = new HashSet<>(passed.keySet());
        if (guestDifficulties.contains("easy")) {
            easyPassed.add("bubble");
            // The transfer already opened the next lesson, so a later Bubble win cannot claim that unlock.
            passed.remove("bubble");
        }
        var requirements = publishedLessons();
        var completed = completedAt(userId);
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
                boolean prerequisitesMet = requirements.get(id).stream().allMatch(completed::containsKey);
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
                java.util.Set.copyOf(completed.keySet()));
    }

    private Map<String, List<String>> publishedLessons() {
        var rules = new LinkedHashMap<String, List<String>>();
        jdbc.sql("""
                select id, array(select jsonb_array_elements_text(coalesce(nullif(config::jsonb->'prerequisites','null'::jsonb),'[]'::jsonb)))
                from algorithms where status='Published'
                """).query((r, i) -> Map.entry(r.getString(1), List.of((String[]) r.getArray(2).getArray())))
                .list().forEach(row -> rules.put(row.getKey(), row.getValue()));
        return rules;
    }

    private Map<String, Instant> completedAt(String userId) {
        var completed = new LinkedHashMap<String, Instant>();
        jdbc.sql("""
                select lesson_id,case when lesson_id like 'linked-%' then max(completed_at) else min(completed_at) end
                from completion_records where user_id=:userId and assignment_id is null and award_recorded
                  and (lesson_id not like 'linked-%' or stage in (1,2,3))
                group by lesson_id having lesson_id not like 'linked-%' or count(distinct stage)=3
                """).param("userId", userId)
                .query((r, i) -> Map.entry(r.getString(1), r.getTimestamp(2).toInstant())).list()
                .forEach(row -> completed.put(row.getKey(), row.getValue()));
        if (completed.containsKey("tree-traversal")) {
            completed.putIfAbsent("tree-bfs", completed.get("tree-traversal"));
            completed.putIfAbsent("tree-dfs", completed.get("tree-traversal"));
        }
        return completed;
    }
}
