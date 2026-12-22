package com.questclusters.data;

import dev.ftb.mods.ftblibrary.snbt.SNBT;
import dev.ftb.mods.ftblibrary.snbt.SNBTCompoundTag;
import net.minecraft.nbt.CompoundTag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads and writes our own .snbt files so that none is ever lost:
 * <ul>
 *   <li>a file is written next to its target and then moved over it, so a crash leaves the old or the new content,
 *       never half of it (FTB Library for 1.20.1 writes straight into the file);</li>
 *   <li>a file that exists but could not be read is remembered. It is not deleted as "no longer needed", and before
 *       something else is written under its name it is renamed to {@code <name>.broken}.</li>
 * </ul>
 */
public final class SafeFiles {
    private static final Logger LOGGER = LoggerFactory.getLogger("QuestClusters/Files");
    public static final String BROKEN = ".broken";

    private static final Set<Path> UNREADABLE = ConcurrentHashMap.newKeySet();
    /** Unreadable files that were renamed because their name was needed: original → kept copy. */
    private static final Map<Path, Path> KEPT = new ConcurrentHashMap<>();

    private SafeFiles() {
    }

    /** The file's content; null if there is no such file, or if it cannot be read (see {@link #isUnreadable}). */
    public static SNBTCompoundTag read(Path file) {
        Path key = key(file);
        if (!Files.exists(file)) {
            UNREADABLE.remove(key);
            return null;
        }
        try {
            SNBTCompoundTag tag = parse(file);
            UNREADABLE.remove(key);
            return tag;
        } catch (Exception e) {
            markUnreadable(file, e.getMessage() == null ? e.toString() : e.getMessage());
            return null;
        }
    }

    /** Reads any .snbt file; throws if it is missing, empty or damaged. */
    public static SNBTCompoundTag parse(Path file) throws IOException {
        if (isBlank(file)) {
            throw new IOException("the file is empty");
        }
        SNBTCompoundTag tag = SNBT.tryRead(file);
        if (tag == null) {
            throw new IOException("no data");
        }
        return tag;
    }

    /** For files that parse but turn out not to hold what they should. */
    public static void markUnreadable(Path file, String reason) {
        if (UNREADABLE.add(key(file))) {
            LOGGER.error("Could not read {}: {}. The file is kept as it is.", file, reason);
        }
    }

    public static boolean isUnreadable(Path file) {
        return UNREADABLE.contains(key(file)) && Files.exists(file);
    }

    /** Writes the file completely or not at all. Returns false (and logs why) if it could not be written. */
    public static boolean write(Path file, CompoundTag tag) {
        try {
            tryWrite(file, tag);
            return true;
        } catch (Exception e) {
            LOGGER.error("Could not write {}", file, e);
            return false;
        }
    }

    public static void tryWrite(Path file, CompoundTag tag) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(tmp, SNBT.writeLines(tag));
        keepUnreadable(file);
        moveOver(tmp, file);
    }

    /** One of several files could not be written. */
    public static final class WriteFailed extends IOException {
        public final transient Path file;
        /** The files written before it have their old content again. */
        public final boolean undone;

        WriteFailed(Path file, boolean undone, Exception cause) {
            super("could not write " + file, cause);
            this.file = file;
            this.undone = undone;
        }
    }

    /** Writes several files that belong together (null: delete). If one fails, the others get their old content back. */
    public static void writeAll(Map<Path, CompoundTag> changes) throws IOException {
        Map<Path, byte[]> before = new HashMap<>();
        for (Path p : changes.keySet()) {
            if (Files.exists(p)) before.put(p, Files.readAllBytes(p));
        }
        List<Path> touched = new ArrayList<>();
        for (Map.Entry<Path, CompoundTag> e : changes.entrySet()) {
            touched.add(e.getKey());
            try {
                if (e.getValue() == null) deleteStale(e.getKey());
                else tryWrite(e.getKey(), e.getValue());
            } catch (IOException | RuntimeException x) {
                throw new WriteFailed(e.getKey(), putBack(touched, before), x);
            }
        }
    }

    private static boolean putBack(List<Path> files, Map<Path, byte[]> before) {
        boolean all = true;
        for (Path p : files) {
            try {
                byte[] old = before.get(p);
                if (old == null) Files.deleteIfExists(p);
                else if (!Files.exists(p) || !Arrays.equals(Files.readAllBytes(p), old)) Files.write(p, old);
            } catch (IOException x) {
                LOGGER.error("Could not put {} back", p, x);
                all = false;
            }
        }
        return all;
    }

    /** Moves {@code from} over {@code to} in one step where the file system can. */
    public static void moveOver(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Deletes a file that is no longer needed, unless it could not be read: then nobody knows what is in it. */
    public static void deleteStale(Path file) throws IOException {
        if (!isUnreadable(file)) {
            Files.deleteIfExists(file);
        }
    }

    /** Files that are there but could not be read. */
    public static List<Path> unreadable() {
        return UNREADABLE.stream().filter(Files::exists).sorted().toList();
    }

    /** Unreadable files that had to make room: original → kept copy. */
    public static Map<Path, Path> kept() {
        return new java.util.TreeMap<>(KEPT);
    }

    /** Another world or book is loaded next. */
    public static void forget() {
        UNREADABLE.clear();
        KEPT.clear();
    }

    private static void keepUnreadable(Path file) throws IOException {
        if (!isUnreadable(file)) {
            return;
        }
        Path kept = file.resolveSibling(file.getFileName() + BROKEN);
        for (int i = 2; Files.exists(kept); i++) {
            kept = file.resolveSibling(file.getFileName() + BROKEN + i);
        }
        Files.move(file, kept);
        UNREADABLE.remove(key(file));
        KEPT.put(key(file), kept);
        LOGGER.error("{} could not be read; kept as {}", file, kept.getFileName());
    }

    /** Empty, or only zero bytes: what a power cut leaves of a file that was being written. */
    private static boolean isBlank(Path file) throws IOException {
        try (var in = new java.io.BufferedInputStream(Files.newInputStream(file))) {
            for (int b = in.read(); b >= 0; b = in.read()) {
                if (b != 0 && !Character.isWhitespace(b)) {
                    return false;
                }
            }
            return true;
        }
    }

    private static Path key(Path file) {
        return file.toAbsolutePath().normalize();
    }
}
