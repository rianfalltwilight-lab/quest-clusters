package com.questclusters.server;

import com.questclusters.data.QuestCluster;
import com.questclusters.data.SafeFiles;
import dev.ftb.mods.ftbquests.util.QuestKey;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** What happens to our data when files of the quest book cannot be read. */
class BrokenBookTest {
    private static final String CUT_OFF = "{\n\tchapter: \"00000000000000A1\"\n\tclusters: [{ id: \"";

    @AfterEach
    void forget() {
        SafeFiles.forget();
    }

    private static QuestCluster cluster(long id, long chapter, long... members) {
        return new QuestCluster(id, chapter, "c" + id, "", QuestCluster.DEFAULT_COLOR, true, 0, 0, 3, 1,
                java.util.Arrays.stream(members).boxed().toList());
    }

    @Test
    void findsChaptersThatWereNotLoaded(@TempDir Path quests) throws Exception {
        assertEquals(List.of(), BookHealth.missingChapters(quests, Set.of(), id -> false), "no chapters folder");
        Path dir = Files.createDirectories(quests.resolve("chapters"));
        Files.writeString(dir.resolve("loaded.snbt"), "{ id: \"00000000000000A1\" }");
        Files.writeString(dir.resolve("renamed.snbt"), "{ id: \"00000000000000A2\" }");
        Files.writeString(dir.resolve("old_id.snbt"), "{ id: 163 }"); // A3, as very old books have it
        Files.writeString(dir.resolve("notes.txt"), "not a chapter");
        Set<Long> chapters = Set.of(0xA1L, 0xA2L, 0xA3L);
        assertEquals(List.of(), BookHealth.missingChapters(quests, Set.of("Loaded.snbt"), chapters::contains));

        Files.writeString(dir.resolve("broken.snbt"), "{ id: \"00000000000000A4\", quests: [");
        Files.writeString(dir.resolve("skipped.snbt"), "{ id: \"00000000000000A5\" }");
        assertEquals(List.of("chapters/broken.snbt", "chapters/skipped.snbt"),
                BookHealth.missingChapters(quests, Set.of("loaded.snbt"), chapters::contains));
    }

    @Test
    void unreadableClusterFileSurvivesSaving(@TempDir Path quests) throws Exception {
        assertTrue(ClusterStorage.save(quests, List.of(cluster(1, 0xA1, 11), cluster(2, 0xA2, 21), cluster(3, 0xA3, 31))));
        Path a1 = ClusterStorage.folder(quests).resolve("00000000000000A1.snbt");
        Path a3 = ClusterStorage.folder(quests).resolve("00000000000000A3.snbt");
        Files.writeString(a1, CUT_OFF);
        List<QuestCluster> loaded = ClusterStorage.load(quests);
        assertEquals(2, loaded.size());

        loaded.removeIf(c -> c.chapterId() == 0xA3L); // deleted in game
        assertTrue(ClusterStorage.save(quests, loaded));
        assertEquals(CUT_OFF, Files.readString(a1), "kept for repair");
        assertFalse(Files.exists(a3), "a chapter without clusters has no file");

        loaded.add(cluster(4, 0xA1, 12)); // a new cluster needs the file's name
        assertTrue(ClusterStorage.save(quests, loaded));
        assertEquals(CUT_OFF, Files.readString(a1.resolveSibling("00000000000000A1.snbt.broken")));
        assertEquals(2, ClusterStorage.load(quests).size());
    }

    @Test
    void failedSaveDeletesNothing(@TempDir Path quests) throws Exception {
        assertTrue(ClusterStorage.save(quests, List.of(cluster(1, 0xA1, 11), cluster(2, 0xA2, 21))));
        Path dir = ClusterStorage.folder(quests);
        Files.createDirectory(dir.resolve("00000000000000A2.snbt.tmp"));
        assertFalse(ClusterStorage.save(quests, List.of(cluster(2, 0xA2, 22))));
        assertTrue(Files.exists(dir.resolve("00000000000000A1.snbt")));
        assertEquals(List.of(21L), ClusterStorage.load(quests).stream().filter(c -> c.id() == 2).findFirst().orElseThrow().members());
    }

    @Test
    void personalStateOfMissingObjectsIsPutAsideAndJoinedAgain() {
        UUID who = new UUID(1, 2);
        PersonalState all = new PersonalState();
        all.progress.put(0xD1L, 5L);
        all.progress.put(0xD2L, 7L);
        all.completed.put(0xD2L, 99L);
        all.count.put(0xD2L, 3);
        all.claimed.put(new QuestKey(who, 0xE1L), 1L);
        all.claimed.put(new QuestKey(who, 0xE2L), 2L);

        Set<Long> ids = Set.of(0xD1L), rewards = Set.of(0xE1L);
        PersonalState active = all.part(ids, rewards, true), rest = all.part(ids, rewards, false);
        assertEquals(Set.of(0xD1L), active.progress.keySet());
        assertTrue(active.completed.isEmpty() && active.count.isEmpty());
        assertEquals(1, active.claimed.size());
        assertEquals(7L, rest.progress.get(0xD2L));
        assertEquals(1, rest.claimed.size());

        active.progress.put(0xD1L, 6L);
        PersonalState saved = PersonalState.read(active.with(rest).write(CompoundTag::new));
        assertEquals(6L, saved.progress.get(0xD1L));
        assertEquals(7L, saved.progress.get(0xD2L));
        assertEquals(99L, saved.completed.get(0xD2L));
        assertEquals(3, saved.count.get(0xD2L));
        assertEquals(all.claimed, saved.claimed);
    }
}
