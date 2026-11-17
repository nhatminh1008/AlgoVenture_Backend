package edu.algoventure.domain.game.bubble;

import edu.algoventure.exception.ApplicationException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import lombok.*;

/**
 * Server-side Bubble Sort replay engine. This is domain logic, not a persistence model or API DTO.
 */
public final class BubbleTrace {
    public static final String KNOWLEDGE_COMPONENT = "bubble.next_swap.v1";

    @Getter
    @Setter
    @EqualsAndHashCode
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Item {
        private int id;
        private int value;
    }

    @Getter
    @Setter
    @EqualsAndHashCode
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Snapshot {
        private List<Item> items;
        private int pair;
        private int end;
        private int pass;
    }

    private final List<Item> items;
    private final boolean descending;
    private int pair = 0;
    private int end;
    private int pass = 1;
    private int comparisons = 0;
    private int swaps = 0;
    private boolean changed = false;
    private boolean done = false;
    private boolean passBoundary = false;

    public BubbleTrace(List<Integer> input) {
        this(input, "ascending");
    }

    public BubbleTrace(List<Integer> input, String sortOrder) {
        descending = "descending".equals(sortOrder);
        items = new ArrayList<>();
        for (int index = 0; index < input.size(); index++) items.add(new Item(index, input.get(index)));
        end = items.size() - 1;
        skip();
    }

    public Snapshot snapshot() {
        return new Snapshot(List.copyOf(items), pair, end, pass);
    }

    public int comparisons() {
        return comparisons;
    }

    public boolean done() {
        return done;
    }

    public List<Item> items() {
        return List.copyOf(items);
    }

    public int pair() {
        return pair;
    }

    public void step(boolean swap) {
        if (swap) {
            Collections.swap(items, pair, pair + 1);
            swaps++;
            changed = true;
        }
        comparisons++;
        boolean last = pair + 1 == end;
        done = last && (!changed || end == 1);
        if (done) end = -1;
        else if (last) {
            end--;
            passBoundary = true;
        } else pair++;
    }

    public void skip() {
        while (!done) {
            if (passBoundary) {
                pair = 0;
                pass++;
                changed = false;
                passBoundary = false;
            }
            if (descending ? items.get(pair).getValue() < items.get(pair + 1).getValue()
                    : items.get(pair).getValue() > items.get(pair + 1).getValue()) break;
            step(false);
        }
    }

    public boolean move(int itemId, int target) {
        int from = -1;
        for (int index = 0; index < items.size(); index++) if (items.get(index).getId() == itemId) from = index;
        if (done || from < 0 || target < 0 || target >= items.size() || from == target)
            throw ApplicationException.validationFailed("Thao tác không phải một quyết định đổi chỗ hợp lệ để ghi log.");
        boolean correct = (from == pair && target == pair + 1) || (from == pair + 1 && target == pair);
        if (correct) {
            step(true);
            skip();
        }
        return correct;
    }
}
