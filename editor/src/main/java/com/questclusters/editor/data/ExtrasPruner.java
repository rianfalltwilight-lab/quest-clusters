package com.questclusters.editor.data;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Drops editor data of objects that no longer exist, and puts it back when they return: FTB Quests' undo brings a
 * deleted or moved quest back under its old id, but knows nothing about its background, its lines or the chapters it
 * unlocks. (Quest clusters have the same in core's ClusterRevival.)
 * <p>
 * Pure logic. What was dropped is remembered for {@link #MAX_AGE_MS}, at most {@link #MAX_ENTRIES} pieces.
 */
public final class ExtrasPruner {
    public static final long MAX_AGE_MS = 60L * 60L * 1000L;
    public static final int MAX_ENTRIES = 4096;

    /** What exists in the quest book right now. */
    public interface Objects {
        boolean chapter(long id);

        boolean quest(long id);

        boolean image(long id);

        /** Node keys on this (existing) chapter's canvas. */
        Set<String> nodes(long chapter);
    }

    /** One dropped piece. */
    private interface Piece {
        /** Puts it back if everything it needs exists. True once there is nothing left to do. */
        boolean restore(BookExtras b, Objects o);
    }

    private record Entry(Piece piece, long time) {
    }

    /** Newest first: pieces of the same line go back in the reverse order. */
    private final Deque<Entry> dropped = new ArrayDeque<>();

    public void clear() {
        dropped.clear();
    }

    public int remembered() {
        return dropped.size();
    }

    private void drop(boolean remember, long now, Piece p) {
        if (!remember) return;
        dropped.addFirst(new Entry(p, now));
        while (dropped.size() > MAX_ENTRIES) dropped.removeLast();
    }

    // ------------------------------------------------------------------ pruning

    /**
     * Drops what has no object any more. Returns true if anything changed.
     *
     * @param remember keep the dropped pieces for {@link #restore} (not for leftovers found while loading)
     */
    public boolean prune(BookExtras b, Objects objects, boolean remember, long now) {
        Objects o = cached(objects);
        boolean[] changed = {false};
        b.chapters.entrySet().removeIf(e -> {
            if (o.chapter(e.getKey())) return false;
            drop(remember, now, new LostChapter(e.getKey(), e.getValue()));
            return changed[0] = true;
        });
        b.quests.entrySet().removeIf(e -> {
            if (o.quest(e.getKey())) return false;
            drop(remember, now, new LostQuest(e.getKey(), e.getValue()));
            return changed[0] = true;
        });
        b.excludedImages.removeIf(id -> {
            if (o.image(id)) return false;
            drop(remember, now, new LostImage(id));
            return changed[0] = true;
        });
        b.chapters.forEach((id, c) -> changed[0] |= pruneChapter(id, c, o, remember, now));
        changed[0] |= b.chapters.values().removeIf(ChapterExtras::isEmpty);
        return changed[0];
    }

    private boolean pruneChapter(long id, ChapterExtras c, Objects o, boolean remember, long now) {
        boolean changed = false;
        for (int i = c.prerequisites.size() - 1; i >= 0; i--) {
            if (o.quest(c.prerequisites.get(i))) continue;
            drop(remember, now, new LostPrerequisite(id, c.prerequisites.remove(i), i));
            changed = true;
        }
        if (c.decorativeLines.isEmpty() && c.hiddenLines.isEmpty() && c.nodeLinePresets.isEmpty()) return changed;
        Set<String> nodes = o.nodes(id);
        for (int i = c.decorativeLines.size() - 1; i >= 0; i--) {
            List<String> line = c.decorativeLines.get(i);
            if (nodes.containsAll(line)) continue;
            List<String> rest = line.stream().filter(nodes::contains).toList();
            if (rest.size() < 2) {
                rest = null;
                c.decorativeLines.remove(i);
            } else {
                c.decorativeLines.set(i, new ArrayList<>(rest));
            }
            drop(remember, now, new LostLine(id, List.copyOf(line), rest, i));
            changed = true;
        }
        for (int i = c.hiddenLines.size() - 1; i >= 0; i--) {
            ChapterExtras.HiddenLine h = c.hiddenLines.get(i);
            if (nodes.contains(h.source()) && nodes.contains(h.dependency())) continue;
            c.hiddenLines.remove(i);
            drop(remember, now, new LostHiddenLine(id, h));
            changed = true;
        }
        for (String node : List.copyOf(c.nodeLinePresets.keySet())) {
            if (nodes.contains(node)) continue;
            drop(remember, now, new LostNodePreset(id, node, c.nodeLinePresets.remove(node)));
            changed = true;
        }
        return changed;
    }

    // ------------------------------------------------------------------ bringing back

    /** Puts back dropped pieces whose objects exist again. Returns true if there were any. */
    public boolean restore(BookExtras b, Objects objects, long now) {
        dropped.removeIf(e -> now - e.time() > MAX_AGE_MS);
        if (dropped.isEmpty()) return false;
        Objects o = cached(objects);
        return dropped.removeIf(e -> e.piece().restore(b, o));
    }

    private record LostChapter(long id, ChapterExtras data) implements Piece {
        public boolean restore(BookExtras b, Objects o) {
            if (!o.chapter(id)) return false;
            b.chapters.putIfAbsent(id, data.copy()); // what is not back yet is pruned (and remembered) again
            return true;
        }
    }

    private record LostQuest(long id, QuestExtras data) implements Piece {
        public boolean restore(BookExtras b, Objects o) {
            if (!o.quest(id)) return false;
            if (b.quest(id).isEmpty()) b.setQuest(id, data);
            return true;
        }
    }

    private record LostImage(long id) implements Piece {
        public boolean restore(BookExtras b, Objects o) {
            if (!o.image(id)) return false;
            b.excludedImages.add(id);
            return true;
        }
    }

    private record LostPrerequisite(long chapter, long quest, int index) implements Piece {
        public boolean restore(BookExtras b, Objects o) {
            if (!o.chapter(chapter) || !o.quest(quest)) return false;
            List<Long> l = b.editChapter(chapter).prerequisites;
            if (!l.contains(quest)) l.add(Math.min(index, l.size()), quest);
            return true;
        }
    }

    /** @param rest what stayed of the line; null if it was dropped as a whole */
    private record LostLine(long chapter, List<String> line, List<String> rest, int index) implements Piece {
        public boolean restore(BookExtras b, Objects o) {
            if (!o.chapter(chapter) || !o.nodes(chapter).containsAll(line)) return false;
            List<List<String>> lines = b.chapter(chapter).decorativeLines;
            if (lines.contains(line)) return true;
            if (rest == null) {
                lines = b.editChapter(chapter).decorativeLines;
                lines.add(Math.min(index, lines.size()), new ArrayList<>(line));
                return true;
            }
            int at = lines.indexOf(rest);
            if (at < 0) return false; // changed since, or a later cut has to be undone first
            lines.set(at, new ArrayList<>(line));
            return true;
        }
    }

    private record LostHiddenLine(long chapter, ChapterExtras.HiddenLine line) implements Piece {
        public boolean restore(BookExtras b, Objects o) {
            if (!o.chapter(chapter) || !o.nodes(chapter).contains(line.source()) || !o.nodes(chapter).contains(line.dependency())) return false;
            ChapterExtras c = b.editChapter(chapter);
            if (c.hiddenLine(line.source(), line.dependency()).isEmpty()) c.hiddenLines.add(line);
            return true;
        }
    }

    private record LostNodePreset(long chapter, String node, String preset) implements Piece {
        public boolean restore(BookExtras b, Objects o) {
            if (!o.chapter(chapter) || !o.nodes(chapter).contains(node)) return false;
            b.editChapter(chapter).nodeLinePresets.putIfAbsent(node, preset);
            return true;
        }
    }

    /** Collecting a chapter's nodes goes through all its objects: once per pass is enough. */
    private static Objects cached(Objects o) {
        Map<Long, Set<String>> nodes = new HashMap<>();
        return new Objects() {
            public boolean chapter(long id) {
                return o.chapter(id);
            }

            public boolean quest(long id) {
                return o.quest(id);
            }

            public boolean image(long id) {
                return o.image(id);
            }

            public Set<String> nodes(long chapter) {
                return nodes.computeIfAbsent(chapter, o::nodes);
            }
        };
    }
}
