package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.dto.request.GameplayEventRequest;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.IntStream;

public final class InsertionTrace {
    private static final int TEMP = -1;

    record Move(String action, int card, int origin, int destination) {}

    public record Metrics(int validMoves, int verifiedErrors) {}

    private InsertionTrace() {}

    static List<Move> plan(List<Integer> input) {
        int[] cards = IntStream.range(0, input.size()).toArray();
        var moves = new ArrayList<Move>();
        for (int cursor = 1; cursor < cards.length; cursor++) {
            int key = cards[cursor];
            if (input.get(cards[cursor - 1]) <= input.get(key)) continue;
            moves.add(new Move("lift", key, cursor, TEMP));
            int hole = cursor;
            while (hole > 0 && input.get(cards[hole - 1]) > input.get(key)) {
                moves.add(new Move("shift", cards[hole - 1], hole - 1, hole));
                cards[hole] = cards[hole - 1];
                hole--;
            }
            moves.add(new Move("insert", key, TEMP, hole));
            cards[hole] = key;
        }
        return moves;
    }

    public static Optional<Metrics> replay(List<Integer> input, List<GameplayEventRequest> events,
                                           List<GameplayActionRequest> completionProof) {
        if (events.size() < 2 || !"started".equals(events.getFirst().getKind())
                || !"completed".equals(events.getLast().getKind())) return Optional.empty();
        var plan = plan(input);
        if (plan.size() != completionProof.size()) return Optional.empty();

        int[] positions = IntStream.range(0, input.size()).toArray();
        int completedMoves = 0;
        int errors = 0;
        boolean paused = false;
        for (var event : events.subList(1, events.size() - 1)) {
            switch (event.getKind()) {
                case "pause" -> paused = true;
                case "resume" -> paused = false;
                case "action" -> {
                    if (paused || completedMoves >= plan.size()) return Optional.empty();
                    Integer card = event.getIndex();
                    Integer target = event.getTarget();
                    if (card == null || card < 0 || card >= positions.length
                            || target != null && (target < TEMP || target >= positions.length || target == positions[card]))
                        return Optional.empty();

                    var next = plan.get(completedMoves);
                    if (card == next.card() && (target == null || target == next.destination())) {
                        if (!next.action().equals(event.getAction())) return Optional.empty();
                        positions[card] = next.destination();
                        completedMoves++;
                        continue;
                    }

                    if (completedMoves > 0) {
                        var previous = plan.get(completedMoves - 1);
                        if (!"insert".equals(previous.action()) && card == previous.card()
                                && Objects.equals(target, previous.origin())) {
                            if (!previous.action().equals(event.getAction())) return Optional.empty();
                            positions[card] = previous.origin();
                            completedMoves--;
                            continue;
                        }
                    }
                    if (!next.action().equals(event.getAction())) return Optional.empty();
                    errors++;
                }
                default -> { return Optional.empty(); }
            }
        }
        if (paused || completedMoves != plan.size()) return Optional.empty();
        for (int i = 0; i < completedMoves; i++) {
            var step = plan.get(i);
            if (!new GameplayActionRequest(step.action(), step.card()).equals(completionProof.get(i)))
                return Optional.empty();
        }
        return Optional.of(new Metrics(completedMoves, errors));
    }
}
