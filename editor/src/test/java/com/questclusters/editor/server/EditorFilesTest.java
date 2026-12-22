package com.questclusters.editor.server;

import com.questclusters.data.SafeFiles;
import com.questclusters.editor.data.BookExtras;
import com.questclusters.editor.data.HeldExtras;
import com.questclusters.editor.data.NodeKeys;
import com.questclusters.editor.data.QuestExtras;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Editor data when files of the quest book cannot be read. */
class EditorFilesTest {
    private static final long A = 0xA1L, B = 0xA2L, QA = 0xD1L, QB = 0xD2L, QB2 = 0xD3L, IMG = 0xE1L;

    @AfterEach
    void forget() {
        SafeFiles.forget();
    }

    private static BookExtras book() {
        BookExtras b = new BookExtras();
        b.sidebarBackground = "quest_clusters:side.png";
        b.editChapter(A).prerequisites.addAll(List.of(QB, QA));
        b.editChapter(B).background = "quest_clusters:b.png";
        b.editChapter(B).decorativeLines.add(List.of(NodeKeys.quest(QB), NodeKeys.quest(QB2)));
        b.setQuest(QA, new QuestExtras("quest_clusters:qa.png", "", false));
        b.setQuest(QB, new QuestExtras("quest_clusters:qb.png", "", true));
        b.excludedImages.add(IMG);
        return b;
    }

    private static long chapterOf(long id) {
        return id == QA ? A : B;
    }

    @Test
    void dataOfMissingChapterSurvivesEditsAndSaves(@TempDir Path quests) {
        assertTrue(EditorStorage.save(quests, book(), new HeldExtras(), EditorFilesTest::chapterOf));

        // chapter B cannot be read by FTB Quests
        Set<Long> there = Set.of(A, QA);
        Map<Long, Long> home = new HashMap<>();
        BookExtras b = EditorStorage.load(quests, home);
        HeldExtras held = HeldExtras.take(b, home, there::contains, there::contains, there::contains);
        assertEquals(Set.of(A), b.chapters.keySet(), "out of play");
        assertEquals(Set.of(QA), b.quests.keySet());
        assertEquals(List.of(QA), b.chapter(A).prerequisites);
        assertTrue(b.excludedImages.isEmpty());

        b.editChapter(A).background = "quest_clusters:new.png"; // somebody edits the rest meanwhile
        b.setQuest(QA, QuestExtras.EMPTY);
        assertTrue(EditorStorage.save(quests, b, held, id -> there.contains(id) ? A : 0L));

        BookExtras again = EditorStorage.load(quests, new HashMap<>());
        assertEquals("quest_clusters:new.png", again.chapter(A).background);
        assertEquals(Set.of(QA, QB), Set.copyOf(again.chapter(A).prerequisites), "also what other chapters say about its quests");
        assertEquals(book().chapter(B).background, again.chapter(B).background);
        assertEquals(book().chapter(B).decorativeLines, again.chapter(B).decorativeLines);
        assertEquals(book().quest(QB), again.quest(QB));
        assertTrue(again.quest(QA).isEmpty(), "edits of the loaded part are saved");
        assertEquals(Set.of(IMG), again.excludedImages);
    }

    @Test
    void unreadableEditorFilesAreKept(@TempDir Path quests) throws Exception {
        assertTrue(EditorStorage.save(quests, book(), new HeldExtras(), EditorFilesTest::chapterOf));
        Path dir = EditorStorage.folder(quests), chapter = dir.resolve(NodeKeys.hex(B) + ".snbt"), sidebar = dir.resolve(EditorStorage.BOOK_FILE);
        Files.writeString(chapter, "{ version: 1, chap");
        Files.writeString(sidebar, "{ version");
        BookExtras b = EditorStorage.load(quests, new HashMap<>());
        assertEquals(Set.of(A), b.chapters.keySet());
        assertTrue(EditorStorage.save(quests, b, new HeldExtras(), EditorFilesTest::chapterOf));
        assertEquals("{ version: 1, chap", Files.readString(chapter));
        assertEquals("{ version", Files.readString(sidebar));

        b.sidebarBackground = "quest_clusters:other.png";
        assertTrue(EditorStorage.save(quests, b, new HeldExtras(), EditorFilesTest::chapterOf));
        assertEquals("{ version", Files.readString(dir.resolve(EditorStorage.BOOK_FILE + SafeFiles.BROKEN)));
        assertEquals("quest_clusters:other.png", EditorStorage.load(quests, new HashMap<>()).sidebarBackground);
    }
}
