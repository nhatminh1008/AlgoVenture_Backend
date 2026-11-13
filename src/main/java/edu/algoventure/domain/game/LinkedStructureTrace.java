package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class LinkedStructureTrace {
  private static final List<Integer> ORIGINAL = List.of(8, 1, 3, 6);
  private static final List<Integer> ADDITIONS = List.of(2, 5, 9);
  private static final List<Integer> REVERSAL = List.of(8, 3, 6, 1, 5);
  private static final int NULL = 0;
  private static final int HEAD = 0;

  private LinkedStructureTrace() {}

  public static boolean supports(String lesson) {
    return switch (lesson) {
      case "linked-list", "linked-insertion", "linked-deletion", "linked-reversal" -> true;
      default -> false;
    };
  }

  public static boolean verifies(String lesson, int stage, List<GameplayActionRequest> actions) {
    if (actions == null) return false;
    return switch (lesson) {
      case "linked-list" -> construction(stage, actions);
      case "linked-insertion" -> edit(stage, false, actions);
      case "linked-deletion" -> edit(stage, true, actions);
      case "linked-reversal" -> reversal(stage, actions);
      default -> false;
    };
  }

  private static boolean construction(int stage, List<GameplayActionRequest> actions) {
    var seen = new HashSet<Integer>();
    if (stage == 1) {
      return actions.size() == 6 && actions.stream().allMatch(action -> "discover".equals(action.action())
          && action.index() < 6 && action.target() == null && seen.add(action.index()));
    }
    return actions.size() == 5 && actions.stream().allMatch(action -> "label".equals(action.action())
        && action.index() >= 1 && action.index() <= 5 && seen.add(action.index()) && action.target() != null
        && action.target() < (action.index() <= 2 ? stage + 3 : 1));
  }

  private static boolean edit(int stage, boolean deletion, List<GameplayActionRequest> actions) {
    var slots = new ArrayList<>(ORIGINAL);
    var links = new HashMap<Integer, Integer>();
    links.put(HEAD, ORIGINAL.getFirst());
    for (int i = 0; i < slots.size(); i++) links.put(slots.get(i), successor(slots, i));
    var additions = ADDITIONS.subList(0, stage);
    var removals = ORIGINAL.subList(0, stage);
    for (var action : actions) {
      int source = action.index();
      Integer target = action.target();
      switch (action.action()) {
        case "place" -> {
          if (deletion || !additions.contains(source) || links.containsKey(source) || target == null || target > slots.size())
            return false;
          slots.add(target.intValue(), source);
          links.put(source, NULL);
        }
        case "connect" -> {
          if (target == null || !links.containsKey(source) || !links.containsKey(target) || source == target.intValue()
              || target.equals(links.get(source))) return false;
          if (deletion) {
            int removed = links.get(source);
            if (!removals.contains(removed) || target.intValue() != links.get(removed).intValue()
                || source != HEAD && !reachable(links).contains(source)) return false;
            links.put(source, target);
          } else {
            int slot = slots.indexOf(source);
            if (target.intValue() != successor(slots, slot)
                || additions.contains(target) && links.get(target) != successor(slots, slot + 1)) return false;
            var before = reachable(links);
            links.put(source, target);
            if (!reachable(links).containsAll(before)) return false;
          }
        }
        case "discard" -> {
          if (!deletion || target != null || !removals.contains(source) || !slots.contains(source)
              || links.containsValue(source)) return false;
          links.remove(source);
          slots.remove(Integer.valueOf(source));
        }
        default -> { return false; }
      }
    }
    return (deletion ? slots.equals(ORIGINAL.subList(stage, ORIGINAL.size()))
        : slots.size() == ORIGINAL.size() + stage && slots.containsAll(additions))
        && chainMatches(slots, links);
  }

  private static boolean reversal(int stage, List<GameplayActionRequest> actions) {
    var expected = REVERSAL.subList(0, stage + 2).reversed();
    if (actions.size() != expected.size() + 1) return false;
    var links = new HashMap<Integer, Integer>();
    for (var action : actions) {
      if ("head".equals(action.action()) && action.target() == null) {
        if (links.putIfAbsent(HEAD, action.index()) != null) return false;
      } else if ("link".equals(action.action()) && expected.contains(action.index()) && action.target() != null) {
        if (links.putIfAbsent(action.index(), action.target()) != null) return false;
      } else return false;
    }
    return chainMatches(expected, links);
  }

  private static boolean chainMatches(List<Integer> slots, Map<Integer, Integer> links) {
    if (!slots.getFirst().equals(links.get(HEAD))) return false;
    for (int i = 0; i < slots.size(); i++) {
      if (!Integer.valueOf(successor(slots, i)).equals(links.get(slots.get(i)))) return false;
    }
    return true;
  }

  private static int successor(List<Integer> slots, int i) {
    return i + 1 < slots.size() ? slots.get(i + 1) : NULL;
  }

  private static Set<Integer> reachable(Map<Integer, Integer> links) {
    var seen = new HashSet<Integer>();
    for (int value = links.get(HEAD); value != NULL && seen.add(value); value = links.get(value)) {
      // Follow each reachable pointer once.
    }
    return seen;
  }
}
