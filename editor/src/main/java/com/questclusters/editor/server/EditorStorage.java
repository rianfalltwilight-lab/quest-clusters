package com.questclusters.editor.server;

import com.questclusters.data.SafeFiles;
import com.questclusters.editor.QuestClustersEditor;
import com.questclusters.editor.data.BookExtras;
import com.questclusters.editor.data.ExtrasNbt;
import com.questclusters.editor.data.HeldExtras;
import com.questclusters.editor.data.NodeKeys;
import com.questclusters.editor.data.QuestExtras;
import dev.ftb.mods.ftblibrary.snbt.SNBTCompoundTag;
import net.minecraft.nbt.CompoundTag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongUnaryOperator;
import java.util.stream.Stream;

/**
 * {@code config/ftbquests/quests/quest_clusters/editor/}: {@code book.snbt} plus one file per chapter. Kept out of
 * FTB Quests' own files, so FTB Quests re-saving a chapter never drops it and removing the module loses nothing else.
 */
public final class EditorStorage {
    public static final String FOLDER = "quest_clusters/editor";
    public static final String BOOK_FILE = "book.snbt";

    private EditorStorage() {
    }

    public static Path folder(Path questsFolder) {
        return questsFolder.resolve(FOLDER);
    }

    /** @param home filled with quest or image id → id of the chapter whose file it is in */
    public static BookExtras load(Path questsFolder, Map<Long, Long> home) {
        BookExtras b = new BookExtras();
        Path dir = folder(questsFolder);
        if (!Files.isDirectory(dir)) {
            return b;
        }
        CompoundTag book = SafeFiles.read(dir.resolve(BOOK_FILE));
        if (book != null) ExtrasNbt.readBook(book, b);
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> p.getFileName().toString().endsWith(".snbt") && !p.getFileName().toString().equals(BOOK_FILE))
                    .sorted().forEach(p -> {
                        CompoundTag t = SafeFiles.read(p);
                        if (t == null) return;
                        BookExtras one = new BookExtras();
                        Long chapter = ExtrasNbt.readChapter(t, one);
                        if (chapter == null) {
                            SafeFiles.markUnreadable(p, "no chapter id");
                            return;
                        }
                        b.chapters.putAll(one.chapters);
                        b.quests.putAll(one.quests);
                        b.excludedImages.addAll(one.excludedImages);
                        one.quests.keySet().forEach(id -> home.put(id, chapter));
                        one.excludedImages.forEach(id -> home.put(id, chapter));
                    });
        } catch (IOException e) {
            QuestClustersEditor.LOGGER.error("Failed to list {}", dir, e);
        }
        return b;
    }

    /**
     * @param held      data of chapters FTB Quests could not load: written back into the files it came from
     * @param chapterOf current chapter id of a quest or image id (0 if unknown: the data is then dropped,
     *                  the object no longer exists)
     * @return false if something could not be written; nothing is deleted then
     */
    public static boolean save(Path questsFolder, BookExtras b, HeldExtras held, LongUnaryOperator chapterOf) {
        Path dir = folder(questsFolder);
        Map<Long, Map<Long, QuestExtras>> quests = new LinkedHashMap<>();
        Map<Long, List<Long>> images = new LinkedHashMap<>();
        b.quests.forEach((id, q) -> {
            long ch = chapterOf.applyAsLong(id);
            if (ch != 0L) quests.computeIfAbsent(ch, k -> new LinkedHashMap<>()).put(id, q);
        });
        for (long id : b.excludedImages) {
            long ch = chapterOf.applyAsLong(id);
            if (ch != 0L) images.computeIfAbsent(ch, k -> new ArrayList<>()).add(id);
        }
        Set<Long> chapters = new java.util.LinkedHashSet<>(b.chapters.keySet());
        chapters.addAll(quests.keySet());
        chapters.addAll(images.keySet());
        chapters.addAll(held.chapters());

        Set<String> written = new HashSet<>();
        boolean ok = true;
        try {
            Files.createDirectories(dir);
            if (!b.sidebarBackground.isEmpty() || !b.linePresets.isEmpty()) {
                ok = SafeFiles.write(dir.resolve(BOOK_FILE), ExtrasNbt.writeBook(b, SNBTCompoundTag::new));
                written.add(BOOK_FILE);
            }
            for (long ch : chapters) {
                CompoundTag t = ExtrasNbt.writeChapter(ch, held.merge(ch, b.chapters.get(ch)),
                        held.merge(ch, quests.getOrDefault(ch, Map.of())),
                        held.merge(ch, images.getOrDefault(ch, List.of())), SNBTCompoundTag::new);
                if (t == null) continue;
                String name = NodeKeys.hex(ch) + ".snbt";
                ok &= SafeFiles.write(dir.resolve(name), t);
                written.add(name);
            }
            if (!ok) {
                return false;
            }
            try (Stream<Path> files = Files.list(dir)) {
                for (Path p : files.toList()) {
                    String n = p.getFileName().toString();
                    if (n.endsWith(".snbt") && !written.contains(n)) SafeFiles.deleteStale(p);
                }
            }
        } catch (IOException e) {
            QuestClustersEditor.LOGGER.error("Failed to save editor data to {}", dir, e);
            return false;
        }
        return true;
    }
}
