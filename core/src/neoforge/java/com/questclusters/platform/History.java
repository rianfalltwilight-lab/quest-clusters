package com.questclusters.platform;

import dev.ftb.mods.ftbquests.quest.BaseQuestFile;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.Movable;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import dev.ftb.mods.ftbquests.quest.history.ChangeType;
import dev.ftb.mods.ftbquests.quest.history.QuestBookEditEvent;
import dev.ftb.mods.ftbquests.quest.history.events.MoveMovableObject;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Edits of the quest book made by the mods. On 1.21.1 they go into FTB Quests' undo/redo history (the arrows in
 * edit mode, Ctrl+Z / Ctrl+Y) and its change log; FTB Quests for 1.20.1 has no history, there they are just applied.
 */
public final class History {
    /** One undoable change. */
    public interface Change {
        boolean apply(ServerQuestFile file);

        boolean applyUndo(ServerQuestFile file);

        List<Component> description(BaseQuestFile file);
    }

    private record Adapter(Change change) implements QuestBookEditEvent {
        @Override
        public boolean apply(ServerQuestFile file) {
            return change.apply(file);
        }

        @Override
        public boolean applyUndo(ServerQuestFile file) {
            return change.applyUndo(file);
        }

        @Override
        public List<Component> description(BaseQuestFile file, ChangeType type) {
            return change.description(file);
        }
    }

    /** FTB Quests' own event, carried through our lists. */
    private record Native(QuestBookEditEvent event) implements Change {
        @Override
        public boolean apply(ServerQuestFile file) {
            return event.apply(file);
        }

        @Override
        public boolean applyUndo(ServerQuestFile file) {
            return event.applyUndo(file);
        }

        @Override
        public List<Component> description(BaseQuestFile file) {
            return event.description(file, ChangeType.INITIAL);
        }
    }

    private History() {
    }

    private static QuestBookEditEvent event(Change c) {
        return c instanceof Native n ? n.event() : new Adapter(c);
    }

    /**
     * Everything that was edited in one {@link #step}. Unlike FTB Quests' composite event it does not stop at an edit
     * that has nothing left to do (its object may be gone by now): the history would be stuck on this step for good.
     */
    private static final class Step implements QuestBookEditEvent {
        private final List<QuestBookEditEvent> edits;
        /** The edits were made one by one; adding the step to the history must not repeat them. */
        private boolean made = true;

        Step(List<QuestBookEditEvent> edits) {
            this.edits = List.copyOf(edits);
        }

        @Override
        public boolean apply(ServerQuestFile file) {
            if (made) {
                made = false;
            } else {
                edits.forEach(e -> e.apply(file));
            }
            return true;
        }

        @Override
        public boolean applyUndo(ServerQuestFile file) {
            for (int i = edits.size() - 1; i >= 0; i--) edits.get(i).applyUndo(file);
            return true;
        }

        @Override
        public List<Component> description(BaseQuestFile file, ChangeType type) {
            List<Component> out = new ArrayList<>();
            for (QuestBookEditEvent e : edits) {
                if (out.size() >= MAX_LIST_SIZE) break; // sent to every editor
                out.addAll(e.description(file, type));
            }
            return List.copyOf(QuestBookEditEvent.takeLimitedElements(out));
        }
    }

    /** The edits of the step being made; null outside of one. Server thread. */
    private static List<QuestBookEditEvent> open;

    /**
     * Everything {@code edits} changes in the quest book is one undo step, FTB Quests' own edits included. Its history
     * keeps 100 steps: something done to hundreds of objects one by one would push out all earlier ones.
     */
    public static void step(ServerQuestFile file, Runnable edits) {
        if (open != null) {
            edits.run();
            return;
        }
        List<QuestBookEditEvent> made = new ArrayList<>();
        open = made;
        try {
            edits.run();
        } finally { // what was changed before an error can still be undone
            open = null;
            if (!made.isEmpty()) file.getHistoryStack().addAndApply(file, new Step(made));
        }
    }

    /** From the mixin into FTB Quests' history: takes an edit that belongs to the open step. */
    public static boolean addToStep(ServerQuestFile file, QuestBookEditEvent edit) {
        if (open == null) return false;
        if (edit.apply(file)) open.add(edit);
        return true;
    }

    /** Applies the changes as one undo step. */
    public static void record(ServerQuestFile file, List<? extends Change> changes) {
        if (changes.size() == 1) {
            file.getHistoryStack().addAndApply(file, event(changes.get(0)));
        } else {
            step(file, () -> changes.forEach(c -> file.getHistoryStack().addAndApply(file, event(c))));
        }
    }

    public static void record(ServerQuestFile file, Change change) {
        record(file, List.of(change));
    }

    /** Moving a quest, link or image (empty if it would not move). */
    public static Optional<Change> move(Movable m, Chapter chapter, double x, double y) {
        return MoveMovableObject.create(m, chapter, x, y).map(Native::new);
    }

    public static boolean locked(Movable m) {
        return m.isPositionLocked();
    }

    /** Text shown in the change log: without click/hover events. */
    public static Component logText(Component c) {
        return QuestBookEditEvent.sanitizeComponent(c);
    }

    /** FTB Quests clears its own history; nothing to do here. */
    public static void clear() {
    }
}
