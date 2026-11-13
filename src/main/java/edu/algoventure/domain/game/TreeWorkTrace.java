package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

public final class TreeWorkTrace {
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final List<Integer> DEEP_SEARCH = List.of(7, 8, 11, 12, 15, 16, 23, 24);
  private static final List<List<Integer>> INSERT_SLOTS = List.of(List.of(3), List.of(7, 12), List.of(11, 14, 21));
  private static final List<List<Integer>> DELETE_EXTRA = List.of(List.of(), List.of(9), List.of(7, 8, 9, 10, 20));
  private static final List<Integer> DELETE_SLOTS = List.of(3, 4, 1);

  private TreeWorkTrace() {}

  public record Round(Map<Integer, Integer> nodes, List<Integer> tasks, List<Integer> layoutSlots) {}

  public static boolean supports(String lesson) {
    return switch (lesson) {
      case "tree-basics", "bst-search", "bst-insert", "bst-delete" -> true;
      default -> false;
    };
  }

  public static List<Round> issue(String lesson) {
    if ("tree-basics".equals(lesson)) {
      var full = randomized(Set.of(0, 1, 2, 3, 4, 5, 6));
      var small = Map.of(0, full.get(0), 1, full.get(1), 2, full.get(2));
      return List.of(basics(small), basics(full), basics(full));
    }
    return IntStream.range(0, 3).mapToObj(round -> issueBst(lesson, round)).toList();
  }

  private static Round basics(Map<Integer, Integer> nodes) {
    return new Round(nodes, List.of(), nodes.keySet().stream().sorted().toList());
  }

  private static Round issueBst(String lesson, int round) {
    int count = "bst-insert".equals(lesson) ? 3 + 4 * round : 7;
    var original = new ArrayList<>(IntStream.range(0, count).boxed().toList());
    var extra = new ArrayList<Integer>();
    int target = -1;
    switch (lesson) {
      case "bst-search" -> {
        original.addAll(DEEP_SEARCH.subList(0, 4 * round));
        var candidates = original.stream().filter(slot -> depth(slot) == round + 2).toList();
        target = candidates.get(RANDOM.nextInt(candidates.size()));
      }
      case "bst-insert" -> extra.addAll(INSERT_SLOTS.get(round));
      case "bst-delete" -> {
        original.addAll(DELETE_EXTRA.get(round));
        target = DELETE_SLOTS.get(round);
      }
      default -> throw new IllegalArgumentException("Unknown BST lesson");
    }
    var shape = new HashSet<>(original);
    shape.addAll(extra);
    var nodes = randomized(shape);
    var tasks = extra.isEmpty() ? List.of(nodes.get(target)) : extra.stream().map(nodes::get).toList();
    var layout = new HashSet<>(original);
    for (int slot : extra) {
      int parent = (slot - 1) / 2;
      layout.add(left(parent));
      layout.add(right(parent));
      nodes.remove(slot);
    }
    return new Round(nodes, tasks, layout.stream().sorted().toList());
  }

  public static boolean verifies(String lesson, List<Round> rounds, List<GameplayActionRequest> actions) {
    if (actions == null) return false;
    var trace = new Trace(actions);
    for (int round = 0; round < rounds.size(); round++) {
      if (!trace.take("round", round, null)) return false;
      var plan = rounds.get(round);
      if ("tree-basics".equals(lesson)) {
        if (!verifyBasics(plan, round, trace)) return false;
      } else if (!verifyBst(lesson, plan, trace)) return false;
    }
    return !trace.remaining();
  }

  private static boolean verifyBasics(Round plan, int round, Trace trace) {
    if (round == 1) {
      var seen = new HashSet<Integer>();
      for (int n = 0; n < 6; n++) {
        var action = trace.next();
        if (action == null || !"label".equals(action.action()) || action.target() == null
            || !plan.nodes().containsKey(action.index()) || !seen.add(action.target())) return false;
        int slot = action.index();
        boolean hasChildren = plan.nodes().containsKey(left(slot)) || plan.nodes().containsKey(right(slot));
        boolean valid = switch (action.target()) {
          case 0 -> slot == 0;
          case 1 -> !hasChildren;
          case 2 -> hasChildren;
          case 3 -> depth(slot) == 2;
          case 4 -> depth(slot) == 0;
          case 5 -> depth(slot) == 1;
          default -> false;
        };
        if (!valid) return false;
      }
      return true;
    }
    var values = new HashSet<>(plan.nodes().values());
    var board = new HashMap<Integer, Integer>();
    for (int n = 0; n < plan.nodes().size(); n++) {
      var action = trace.next();
      if (action == null || !"node".equals(action.action()) || !values.remove(action.target())
          || board.putIfAbsent(action.index(), action.target()) != null) return false;
    }
    var visited = new HashSet<Integer>();
    return validTree(board, 0, 0, 100, visited) && visited.size() == board.size();
  }

  private static boolean validTree(Map<Integer, Integer> board, int slot, int min, int max, Set<Integer> visited) {
    Integer value = board.get(slot);
    return value == null || value > min && value < max && visited.add(slot)
        && validTree(board, left(slot), min, value, visited) && validTree(board, right(slot), value, max, visited);
  }

  private static boolean verifyBst(String lesson, Round plan, Trace trace) {
    var nodes = new HashMap<>(plan.nodes());
    for (int value : plan.tasks()) {
      int slot = 0;
      while (nodes.containsKey(slot)) {
        if (!trace.take("visit", slot, null)) return false;
        int current = nodes.get(slot);
        if (current == value) break;
        slot = value < current ? left(slot) : right(slot);
      }
      if ("bst-insert".equals(lesson)) {
        if (nodes.containsKey(slot) || !trace.take("insert", slot, value)) return false;
        nodes.put(slot, value);
      } else if (!nodes.containsKey(slot)) return false;
      else if ("bst-delete".equals(lesson) && !verifyDeletion(nodes, slot, trace)) return false;
    }
    return true;
  }

  private static boolean verifyDeletion(Map<Integer, Integer> nodes, int slot, Trace trace) {
    if (!trace.take("remove", slot, null)) return false;
    int left = left(slot), right = right(slot);
    if (!nodes.containsKey(left)) return !nodes.containsKey(right) || trace.take("replace", right, slot);
    if (!nodes.containsKey(right)) return trace.take("replace", left, slot);
    int successor = right;
    while (true) {
      if (!trace.take("visit", successor, null)) return false;
      if (!nodes.containsKey(left(successor))) break;
      successor = left(successor);
    }
    return trace.take("replace", successor, slot)
        && (!nodes.containsKey(right(successor)) || trace.take("replace", right(successor), successor));
  }

  private static Map<Integer, Integer> randomized(Set<Integer> shape) {
    var values = new ArrayList<>(IntStream.rangeClosed(1, 99).boxed().toList());
    Collections.shuffle(values, RANDOM);
    var sorted = values.subList(0, shape.size()).stream().sorted().iterator();
    var slots = new ArrayList<Integer>();
    inOrder(shape, 0, slots);
    var nodes = new HashMap<Integer, Integer>();
    for (int slot : slots) nodes.put(slot, sorted.next());
    return nodes;
  }

  private static void inOrder(Set<Integer> shape, int slot, List<Integer> slots) {
    if (!shape.contains(slot)) return;
    inOrder(shape, left(slot), slots);
    slots.add(slot);
    inOrder(shape, right(slot), slots);
  }

  private static int left(int slot) { return 2 * slot + 1; }
  private static int right(int slot) { return 2 * slot + 2; }
  private static int depth(int slot) { return 31 - Integer.numberOfLeadingZeros(slot + 1); }

  private static final class Trace {
    private final List<GameplayActionRequest> actions;
    private int cursor;

    Trace(List<GameplayActionRequest> actions) { this.actions = actions; }
    boolean remaining() { return cursor < actions.size(); }
    GameplayActionRequest next() { return remaining() ? actions.get(cursor++) : null; }
    boolean take(String kind, int index, Integer target) {
      var action = next();
      return action != null && kind.equals(action.action()) && action.index() == index
          && java.util.Objects.equals(action.target(), target);
    }
  }
}
