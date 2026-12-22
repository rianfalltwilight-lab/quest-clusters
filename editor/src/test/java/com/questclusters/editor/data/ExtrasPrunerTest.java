package com.questclusters.editor.data;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ExtrasPrunerTest {
    private static final long C1 = 0xC1L, C2 = 0xC2L, Q1 = 0xD1L, Q2 = 0xD2L, Q3 = 0xD3L, Q4 = 0xD4L, IMG = 0xE1L;

    /** Quests by chapter; a quest's node key is on the canvas of its chapter. */
    private static final class Book implements ExtrasPruner.Objects {
        final Map<Long, Set<Long>> chapters = new HashMap<>();
        final Set<Long> images = new HashSet<>();

        Book with(long chapter, Long... quests) {
            chapters.put(chapter, new HashSet<>(List.of(quests)));
            return this;
        }

        public boolean chapter(long id) {
            return chapters.containsKey(id);
        }

        public boolean quest(long id) {
            return chapters.values().stream().anyMatch(q -> q.contains(id));
        }

        public boolean image(long id) {
            return images.contains(id);
        }

        public Set<String> nodes(long chapter) {
            Set<String> out = new HashSet<>();
            chapters.get(chapter).forEach(q -> out.add(NodeKeys.quest(q)));
            return out;
        }
    }

    private static List<String> line(long... quests) {
        List<String> out = new ArrayList<>();
        for (long q : quests) out.add(NodeKeys.quest(q));
        return out;
    }

    private static BookExtras extras() {
        BookExtras b = new BookExtras();
        ChapterExtras c = b.editChapter(C1);
        c.background = "quest_clusters:c1.png";
        c.decorativeLines.add(line(Q1, Q2, Q3));
        c.decorativeLines.add(line(Q2, Q4));
        c.hiddenLines.add(new ChapterExtras.HiddenLine(NodeKeys.quest(Q1), NodeKeys.quest(Q2), true));
        c.nodeLinePresets.put(NodeKeys.quest(Q2), "p1");
        b.editChapter(C2).prerequisites.add(Q2);
        b.setQuest(Q2, new QuestExtras("quest_clusters:q2.png", "", false));
        b.excludedImages.add(IMG);
        return b;
    }

    private static void assertSame(BookExtras expected, BookExtras actual) {
        for (BookExtras b : List.of(expected, actual)) { // the order of the chapters does not matter
            Map<Long, ChapterExtras> sorted = new java.util.TreeMap<>(b.chapters);
            b.chapters.clear();
            b.chapters.putAll(sorted);
        }
        assertEquals(ExtrasNbt.writeAll(expected), ExtrasNbt.writeAll(actual));
    }

    @Test
    void undoneDeleteBringsEverythingBack() {
        Book book = new Book().with(C1, Q1, Q2, Q3, Q4).with(C2);
        book.images.add(IMG);
        BookExtras b = extras();
        ExtrasPruner p = new ExtrasPruner();
        assertFalse(p.prune(b, book, true, 0L), "nothing to drop");

        book.chapters.get(C1).remove(Q2);
        book.images.clear();
        assertTrue(p.prune(b, book, true, 1_000L));
        assertEquals(List.of(line(Q1, Q3)), b.chapter(C1).decorativeLines);
        assertTrue(b.chapter(C1).hiddenLines.isEmpty() && b.chapter(C1).nodeLinePresets.isEmpty());
        assertTrue(b.quest(Q2).isEmpty() && b.excludedImages.isEmpty() && !b.chapters.containsKey(C2));
        assertFalse(p.restore(b, book, 2_000L), "still gone");
        assertFalse(p.prune(b, book, true, 2_000L), "and nothing changes while waiting");

        book.chapters.get(C1).add(Q2); // minutes later: undo
        book.images.add(IMG);
        assertTrue(p.restore(b, book, 300_000L));
        assertSame(extras(), b);
        assertFalse(p.prune(b, book, true, 300_000L));
        assertEquals(0, p.remembered());
    }

    @Test
    void severalDeletesComeBackInReverse() {
        Book book = new Book().with(C1, Q1, Q2, Q3, Q4).with(C2);
        BookExtras b = new BookExtras();
        b.editChapter(C1).decorativeLines.add(line(Q1, Q2, Q3, Q4));
        ExtrasPruner p = new ExtrasPruner();
        book.chapters.get(C1).remove(Q1);
        p.prune(b, book, true, 0L);
        book.chapters.get(C1).remove(Q2);
        p.prune(b, book, true, 0L);
        book.chapters.get(C1).remove(Q3);
        p.prune(b, book, true, 0L);
        assertTrue(b.chapters.isEmpty());

        book.chapters.get(C1).add(Q3);
        p.restore(b, book, 1L);
        assertEquals(List.of(line(Q3, Q4)), b.chapter(C1).decorativeLines);
        book.chapters.get(C1).addAll(List.of(Q1, Q2)); // two undo steps within one check
        p.restore(b, book, 2L);
        assertEquals(List.of(line(Q1, Q2, Q3, Q4)), b.chapter(C1).decorativeLines);
    }

    @Test
    void deletedChapterComesBackWithItsQuests() {
        Book book = new Book().with(C1, Q1, Q2, Q3, Q4).with(C2);
        book.images.add(IMG);
        BookExtras b = extras();
        ExtrasPruner p = new ExtrasPruner();
        Set<Long> quests = book.chapters.remove(C1);
        assertTrue(p.prune(b, book, true, 0L));
        assertFalse(b.chapters.containsKey(C1));
        book.chapters.put(C1, quests);
        assertTrue(p.restore(b, book, 1L));
        assertSame(extras(), b);
    }

    @Test
    void newerDataWinsAndOldPiecesExpire() {
        Book book = new Book().with(C1, Q1, Q3, Q4).with(C2);
        BookExtras b = extras();
        ExtrasPruner p = new ExtrasPruner();
        p.prune(b, book, true, 0L);
        book.chapters.get(C1).add(Q2);
        QuestExtras own = new QuestExtras("quest_clusters:other.png", "", false);
        b.setQuest(Q2, own);
        p.restore(b, book, 1L);
        assertEquals(own, b.quest(Q2));

        BookExtras late = extras();
        ExtrasPruner q = new ExtrasPruner();
        book.chapters.get(C1).remove(Q2);
        q.prune(late, book, true, 0L);
        book.chapters.get(C1).add(Q2);
        assertFalse(q.restore(late, book, ExtrasPruner.MAX_AGE_MS + 1L));
        assertEquals(0, q.remembered());
    }

    @Test
    void leftoversFoundWhileLoadingAreForgotten() {
        BookExtras b = extras();
        ExtrasPruner p = new ExtrasPruner();
        assertTrue(p.prune(b, new Book(), false, 0L));
        assertTrue(b.chapters.isEmpty() && b.quests.isEmpty() && b.excludedImages.isEmpty());
        assertEquals(0, p.remembered());
    }
}
