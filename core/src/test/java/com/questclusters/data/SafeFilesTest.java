package com.questclusters.data;

import dev.ftb.mods.ftblibrary.snbt.SNBTCompoundTag;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class SafeFilesTest {
    private static final String CUT_OFF = "{\n\tversion: 1\n\tquests: [\n\t\t{ quest: \"00";

    @AfterEach
    void forget() {
        SafeFiles.forget();
    }

    private static SNBTCompoundTag tag(String value) {
        SNBTCompoundTag t = new SNBTCompoundTag();
        t.putString("value", value);
        return t;
    }

    private static List<String> names(Path dir) throws Exception {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void writesAndReadsBack(@TempDir Path tmp) throws Exception {
        Path f = tmp.resolve("new/folder/a.snbt");
        assertNull(SafeFiles.read(f));
        assertFalse(SafeFiles.isUnreadable(f), "a file that is not there is not a broken one");
        assertTrue(SafeFiles.write(f, tag("任务")));
        assertTrue(SafeFiles.write(f, tag("第二次")));
        assertEquals("第二次", SafeFiles.read(f).getString("value"));
        assertEquals(List.of("a.snbt"), names(f.getParent()), "no temporary file left");
    }

    @Test
    void unreadableFileIsNeverDeletedOrOverwritten(@TempDir Path tmp) throws Exception {
        Path f = tmp.resolve("scoring.snbt");
        Files.writeString(f, CUT_OFF);
        assertNull(SafeFiles.read(f));
        assertEquals(List.of(f), SafeFiles.unreadable());
        SafeFiles.deleteStale(f);
        assertEquals(CUT_OFF, Files.readString(f), "not cleaned up as a leftover");

        assertTrue(SafeFiles.write(f, tag("x")));
        assertEquals("x", SafeFiles.read(f).getString("value"));
        assertEquals(CUT_OFF, Files.readString(tmp.resolve("scoring.snbt.broken")));
        assertEquals(tmp.resolve("scoring.snbt.broken"), SafeFiles.kept().get(f));
        assertTrue(SafeFiles.unreadable().isEmpty());

        Files.writeString(f, "{ again");
        assertNull(SafeFiles.read(f));
        assertTrue(SafeFiles.write(f, tag("y")));
        assertEquals("{ again", Files.readString(tmp.resolve("scoring.snbt.broken2")), "earlier copies stay");
        assertEquals(CUT_OFF, Files.readString(tmp.resolve("scoring.snbt.broken")));
    }

    @Test
    void repairedFileIsReadAgain(@TempDir Path tmp) throws Exception {
        Path f = tmp.resolve("a.snbt");
        Files.writeString(f, CUT_OFF);
        assertNull(SafeFiles.read(f));
        Files.writeString(f, "{ value: \"good\" }");
        assertEquals("good", SafeFiles.read(f).getString("value"));
        assertFalse(SafeFiles.isUnreadable(f));
        assertTrue(SafeFiles.write(f, tag("z")));
        assertEquals(List.of("a.snbt"), names(tmp), "nothing to keep any more");
    }

    @Test
    void emptyFilesCountAsUnreadable(@TempDir Path tmp) throws Exception {
        Path empty = tmp.resolve("empty.snbt"), zeros = tmp.resolve("zeros.snbt"), none = tmp.resolve("none.snbt");
        Files.write(empty, new byte[0]);
        Files.write(zeros, new byte[64]);
        Files.writeString(none, "{ }");
        assertNull(SafeFiles.read(empty));
        assertNull(SafeFiles.read(zeros));
        assertNotNull(SafeFiles.read(none), "no data is fine");
        assertEquals(List.of(empty, zeros), SafeFiles.unreadable());
    }

    @Test
    void failedWriteKeepsTheOldContent(@TempDir Path tmp) throws Exception {
        Path f = tmp.resolve("a.snbt");
        assertTrue(SafeFiles.write(f, tag("old")));
        Files.createDirectory(tmp.resolve("a.snbt.tmp")); // the temporary file cannot be written
        assertFalse(SafeFiles.write(f, tag("new")));
        assertEquals("old", SafeFiles.read(f).getString("value"));
    }

    @Test
    void filesThatBelongTogetherAreWrittenTogether(@TempDir Path tmp) throws Exception {
        Path a = tmp.resolve("a.snbt"), gone = tmp.resolve("gone.snbt"), added = tmp.resolve("added.snbt"), bad = tmp.resolve("bad.snbt");
        SafeFiles.tryWrite(a, tag("old"));
        SafeFiles.tryWrite(gone, tag("gone"));
        SafeFiles.tryWrite(bad, tag("bad"));
        Map<Path, CompoundTag> changes = new LinkedHashMap<>();
        changes.put(a, tag("new"));
        changes.put(gone, null);
        changes.put(added, tag("added"));
        changes.put(bad, tag("never"));
        Files.createDirectory(tmp.resolve("bad.snbt.tmp")); // this one cannot be written

        var e = assertThrows(SafeFiles.WriteFailed.class, () -> SafeFiles.writeAll(changes));
        assertTrue(e.undone);
        assertEquals(bad, e.file);
        assertEquals("old", SafeFiles.read(a).getString("value"));
        assertEquals("gone", SafeFiles.read(gone).getString("value"));
        assertFalse(Files.exists(added));
        assertEquals("bad", SafeFiles.read(bad).getString("value"));

        Files.delete(tmp.resolve("bad.snbt.tmp"));
        SafeFiles.writeAll(changes);
        assertEquals("new", SafeFiles.read(a).getString("value"));
        assertFalse(Files.exists(gone));
        assertEquals("added", SafeFiles.read(added).getString("value"));
    }
}
