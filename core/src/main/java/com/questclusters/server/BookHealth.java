package com.questclusters.server;

import com.questclusters.QuestClusters;
import com.questclusters.api.QuestBookHooks;
import com.questclusters.data.QuestCluster;
import com.questclusters.data.SafeFiles;
import com.questclusters.platform.Ftbq;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.LongPredicate;
import java.util.stream.Stream;

/**
 * Did FTB Quests load the whole quest book? It skips chapter files it cannot read. The quests in them are then missing
 * but not deleted, so our data about them must not be dropped as leftovers: modules check {@link #complete()} when
 * they load, and keep what belongs to missing objects until the file is repaired.
 * <p>
 * Also tells admins in game which files could not be read.
 */
public final class BookHealth implements QuestBookHooks.Listener {
    public static final BookHealth INSTANCE = new BookHealth();
    private static List<String> missing = List.of();
    private static boolean complete = true;
    private static boolean announce;

    private BookHealth() {
    }

    /** False while there are chapter files FTB Quests did not load (or it loaded no chapter at all). */
    public static boolean complete() {
        return complete;
    }

    /** Chapter files that are not in the loaded book. */
    public static List<String> missingChapters() {
        return missing;
    }

    /** Right after FTB Quests loaded the book, before anything of ours is read. */
    static void check(ServerQuestFile file) {
        announce = true;
        if (file.getFolder() == null) {
            missing = List.of();
            complete = true;
            return;
        }
        Set<String> loaded = new HashSet<>();
        List<Chapter> chapters = file.getAllChapters();
        chapters.forEach(c -> Ftbq.chapterFileName(c).ifPresent(loaded::add));
        missing = missingChapters(file.getFolder(), loaded, id -> file.getBase(id) instanceof Chapter);
        complete = missing.isEmpty() && !chapters.isEmpty();
        if (!missing.isEmpty()) {
            QuestClusters.LOGGER.error("FTB Quests did not load {}: the data about these chapters is kept until they can be read", missing);
        }
    }

    /**
     * The chapter files on disk that are not part of the loaded book.
     *
     * @param loadedFiles file names of the loaded chapters (only the others have to be opened)
     */
    static List<String> missingChapters(Path questsFolder, Set<String> loadedFiles, LongPredicate chapterLoaded) {
        Path dir = questsFolder.resolve("chapters");
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        Set<String> known = new HashSet<>();
        loadedFiles.forEach(n -> known.add(n.toLowerCase(Locale.ROOT)));
        List<String> out = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".snbt")).sorted().toList()) {
                String name = p.getFileName().toString();
                if (known.contains(name.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                try {
                    if (chapterLoaded.test(id(SafeFiles.parse(p)))) {
                        continue;
                    }
                } catch (Exception ignored) { // FTB Quests has logged why
                }
                out.add("chapters/" + name);
            }
        } catch (IOException e) {
            QuestClusters.LOGGER.error("Failed to list {}", dir, e);
            out.add("chapters");
        }
        return out;
    }

    private static long id(CompoundTag chapter) {
        return chapter.get("id") instanceof NumericTag n ? n.getAsLong() : QuestCluster.idFromString(chapter.getString("id"));
    }

    // ---------------------------------------------------------------- telling the admins

    @Override
    public void unloaded() {
        missing = List.of();
        complete = true;
        announce = false;
        SafeFiles.forget();
    }

    @Override
    public void tick(ServerQuestFile file) {
        if (!announce) {
            return;
        }
        announce = false; // a reload: tell the admins who are already online, once every module has read its files
        file.server.getPlayerList().getPlayers().forEach(this::login);
    }

    @Override
    public void login(ServerPlayer player) {
        if (MigrationNotice.isAdmin(player)) {
            messages(ServerQuestFile.INSTANCE == null ? null : ServerQuestFile.INSTANCE.getFolder()).forEach(player::sendSystemMessage);
        }
    }

    static List<Component> messages(Path questsFolder) {
        List<Path> own = SafeFiles.unreadable();
        var kept = SafeFiles.kept();
        List<Component> out = new ArrayList<>();
        if (missing.isEmpty() && own.isEmpty() && kept.isEmpty()) {
            return out;
        }
        out.add(tr("title").withStyle(ChatFormatting.RED));
        missing.forEach(n -> out.add(line(n)));
        own.forEach(p -> out.add(line(name(questsFolder, p))));
        kept.forEach((p, k) -> out.add(line(name(questsFolder, p) + " → " + k.getFileName())));
        if (!missing.isEmpty()) out.add(tr("chapters").withStyle(ChatFormatting.GRAY));
        if (!own.isEmpty()) out.add(tr("own").withStyle(ChatFormatting.GRAY));
        if (!kept.isEmpty()) out.add(tr("kept").withStyle(ChatFormatting.GRAY));
        return out;
    }

    private static MutableComponent tr(String key) {
        return Component.translatable("quest_clusters.files." + key);
    }

    private static Component line(String text) {
        return Component.literal("  ✘ ").withStyle(ChatFormatting.RED).append(Component.literal(text).withStyle(ChatFormatting.WHITE));
    }

    /** Relative to the quest book folder; world files by their name. */
    private static String name(Path questsFolder, Path p) {
        Path root = questsFolder == null ? null : questsFolder.toAbsolutePath().normalize();
        return root != null && p.startsWith(root) ? root.relativize(p).toString().replace('\\', '/') : "data/" + p.getFileName();
    }
}
