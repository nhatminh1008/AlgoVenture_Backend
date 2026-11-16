package edu.algoventure.domain.game;

import edu.algoventure.exception.ApplicationException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

public final class SandboxCollectionTrace {
    private static final Pattern OPERAND = Pattern.compile("-?[0-9]+");
    private static final Pattern ANSWER_NUMBER = Pattern.compile("[+-]?[0-9]+");
    private static final Pattern ANSWER_SEPARATOR = Pattern.compile("[\\s,;→>]+", Pattern.UNICODE_CHARACTER_CLASS);

    private SandboxCollectionTrace() {
    }

    public static boolean grade(String type, List<String> commands, String question, String answer) {
        boolean stack = type.equals("stack");
        String insert = stack ? "PUSH " : "ENQUEUE ";
        String remove = stack ? "POP" : "DEQUEUE";
        String peek = stack ? "PEEK" : "FRONT";
        var items = new ArrayDeque<Integer>();
        var removed = new ArrayList<Integer>();

        for (String command : commands) {
            if (command.startsWith(insert)) {
                if (items.size() == 8) throw ApplicationException.validationFailed("Tối đa 8 phần tử cùng lúc.");
                items.addLast(operand(command.substring(insert.length())));
            } else if (command.equals(remove)) {
                Integer item = stack ? items.pollLast() : items.pollFirst();
                if (item != null) removed.add(item);
            } else if (!command.equals(peek)) {
                throw ApplicationException.validationFailed("Lệnh không hợp lệ cho mô phỏng đã chọn.");
            }
        }

        if (question.equals("complexity")) return answer.equals("O(1)");

        var tokens = Arrays.stream(ANSWER_SEPARATOR.split(answer)).filter(token -> !token.isEmpty()).toList();
        if (removed.isEmpty()) return tokens.size() == 1 && tokens.getFirst().equalsIgnoreCase("rỗng");
        if (tokens.size() != removed.size()) return false;
        for (int i = 0; i < removed.size(); i++) {
            if (!ANSWER_NUMBER.matcher(tokens.get(i)).matches()) return false;
            try {
                if (Integer.parseInt(tokens.get(i)) != removed.get(i)) return false;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return true;
    }

    private static int operand(String value) {
        if (OPERAND.matcher(value).matches()) {
            try {
                int number = Integer.parseInt(value);
                if (number >= -99 && number <= 99) return number;
            } catch (NumberFormatException ignored) {
                // Out of range for the simulator.
            }
        }
        throw ApplicationException.validationFailed("Mỗi số phải là số nguyên từ -99 đến 99.");
    }
}
