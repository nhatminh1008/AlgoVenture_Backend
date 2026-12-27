package edu.algoventure.domain.game;

import edu.algoventure.dto.request.GameplayActionRequest;
import java.util.List;
import java.util.Objects;

/** Full replays fail on a missing decision. A valid prefix can end at any decision. */
final class ActionCursor {
    private final List<GameplayActionRequest> actions;
    final boolean prefix;
    private int cursor;

    ActionCursor(List<GameplayActionRequest> actions, boolean prefix) {
        this.actions = actions;
        this.prefix = prefix;
    }

    boolean remaining() {
        return cursor < actions.size();
    }

    GameplayActionRequest next() {
        if (remaining()) return actions.get(cursor++);
        if (prefix) throw IncompletePrefix.INSTANCE;
        return null;
    }

    int take(String kind) {
        var action = next();
        return action != null && kind.equals(action.action()) && action.target() == null ? action.index() : -1;
    }

    boolean take(String kind, int index, Integer target) {
        var action = next();
        return action != null && kind.equals(action.action()) && action.index() == index
                && Objects.equals(action.target(), target);
    }

    static final class IncompletePrefix extends RuntimeException {
        private static final IncompletePrefix INSTANCE = new IncompletePrefix();

        private IncompletePrefix() {
            super(null, null, false, false);
        }
    }
}
