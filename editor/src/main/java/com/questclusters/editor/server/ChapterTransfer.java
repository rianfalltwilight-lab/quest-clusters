package com.questclusters.editor.server;

import com.questclusters.data.SafeFiles;
import com.questclusters.editor.QuestClustersEditor;
import com.questclusters.editor.data.BookExtras;
import com.questclusters.editor.data.ChapterBundle;
import com.questclusters.editor.data.ExtrasNbt;
import com.questclusters.editor.data.LinePreset;
import com.questclusters.editor.data.NodeKeys;
import com.questclusters.migration.MigrationRunner;
import com.questclusters.platform.Rl;
import com.questclusters.server.ClusterStorage;
import dev.ftb.mods.ftblibrary.snbt.SNBTCompoundTag;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.ChapterGroup;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.loading.FMLPaths;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Moves one chapter between quest books as a zip in {@code config/ftbquests/exports/}. FTB Quests 2101 keeps titles
 * and descriptions in {@code lang/} files keyed by object id, so the chapter file alone is not enough: the package
 * also carries those entries, our sidecar data, the reward tables used and pasted images.
 * <p>
 * Everything works on the files of the saved book. After an import the caller reloads the book.
 */
public final class ChapterTransfer {
    private static final int FORMAT = 1;
    private static final long MAX_SIZE = 64L << 20;
    /** The only entries read from a package; anything else (and any path trick) is ignored. */
    private static final Pattern ENTRY = Pattern.compile(
            "(manifest|chapter|clusters|editor|presets|scoring|limits)\\.snbt"
                    + "|lang/[A-Za-z0-9_]+\\.snbt|reward_tables/[^/\\\\:]+\\.snbt|images/(pasted|legacy)/clipboard_[0-9]+\\.png");

    public enum Mode {
        /** Fails if any id of the package is already in the book. */
        NEW,
        /** Overwrites the chapter with the same id, keeping ids and therefore player progress. */
        REPLACE,
        /** Imports under new ids next to whatever is there. */
        COPY
    }

    /** A reason the transfer cannot be done, shown to whoever asked. */
    public static final class Refused extends Exception {
        public final transient Component reason;

        Refused(String key, Object... args) {
            super(key);
            this.reason = tr(key, args);
        }
    }

    public record Result(Path file, long chapter, List<Component> notes) {
    }

    private ChapterTransfer() {
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("quest_clusters_editor.transfer." + key, args);
    }

    public static Path exportFolder(ServerQuestFile file) {
        return file.getFolder().resolveSibling("exports");
    }

    public static List<String> exports(ServerQuestFile file) {
        try (Stream<Path> files = Files.list(exportFolder(file))) {
            return files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".zip"))
                    .map(n -> n.substring(0, n.length() - 4)).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    // ------------------------------------------------------------------ export

    public static Result export(ServerQuestFile file, Chapter chapter) throws IOException, Refused {
        file.saveNow();
        Path quests = file.getFolder();
        Path chapterFile = chapterFile(quests, chapter.id);
        if (chapterFile == null) throw new Refused("no_file");
        String name = baseName(chapterFile);
        String hex = NodeKeys.hex(chapter.id);

        Map<String, CompoundTag> parts = new LinkedHashMap<>();
        CompoundTag data = read(chapterFile);
        parts.put("chapter.snbt", data);
        CompoundTag clusters = readIfPresent(ClusterStorage.folder(quests).resolve(hex + ".snbt"));
        if (clusters != null) parts.put("clusters.snbt", clusters);
        Set<Long> ids = ChapterBundle.definedIds(data, clusters);

        CompoundTag editor = readIfPresent(EditorStorage.folder(quests).resolve(hex + ".snbt"));
        if (editor != null) parts.put("editor.snbt", editor);
        CompoundTag book = readIfPresent(EditorStorage.folder(quests).resolve(EditorStorage.BOOK_FILE));
        if (book != null && book.contains("line_presets")) {
            CompoundTag presets = new SNBTCompoundTag();
            presets.put("line_presets", book.get("line_presets"));
            parts.put("presets.snbt", presets);
        }
        CompoundTag scoring = readIfPresent(ClusterStorage.folder(quests).resolve("scoring.snbt"));
        if (scoring != null) {
            ListTag own = new ListTag();
            for (Tag t : scoring.getList("quests", Tag.TAG_COMPOUND)) {
                Long q = NodeKeys.parseHex(((CompoundTag) t).getString("quest"));
                if (q != null && ids.contains(q)) own.add(t);
            }
            if (!own.isEmpty()) {
                CompoundTag part = new SNBTCompoundTag();
                part.putInt("version", 1);
                part.put("quests", own);
                parts.put("scoring.snbt", part);
            }
        }
        CompoundTag limits = readIfPresent(ClusterStorage.folder(quests).resolve("limits.snbt"));
        if (limits != null) {
            CompoundTag part = filterLimits(limits, ids, true);
            if (part != null) parts.put("limits.snbt", part);
        }

        // reward tables used by the chapter
        Set<Long> tables = ChapterBundle.rewardTables(data);
        Set<Long> owners = new HashSet<>(ids);
        for (Path p : snbtFiles(quests.resolve("reward_tables"))) {
            CompoundTag table = read(p);
            Long id = NodeKeys.parseHex(table.getString("id"));
            if (id == null || !tables.contains(id)) continue;
            parts.put("reward_tables/" + p.getFileName(), table);
            owners.add(id);
            table.getList("rewards", Tag.TAG_COMPOUND)
                    .forEach(r -> {
                        Long entry = NodeKeys.parseHex(((CompoundTag) r).getString("id"));
                        if (entry != null) owners.add(entry);
                    });
        }

        // translations (FTB Quests 2101; older books keep their text in the chapter file)
        for (Path p : snbtFiles(quests.resolve("lang"))) {
            CompoundTag picked = new SNBTCompoundTag();
            ChapterBundle.copyTranslations(read(p), owners, picked);
            if (!picked.isEmpty()) parts.put("lang/" + p.getFileName(), picked);
        }

        CompoundTag manifest = new SNBTCompoundTag();
        manifest.putInt("format", FORMAT);
        manifest.putString("minecraft", gameVersion());
        manifest.putString("chapter", hex);
        manifest.putString("filename", name);
        ChapterGroup group = chapter.getGroup();
        if (!group.isDefaultGroup()) {
            manifest.putString("group", NodeKeys.hex(group.id));
            manifest.putString("group_title", group.getTitle().getString());
        }

        Set<ChapterBundle.Image> images = new java.util.LinkedHashSet<>();
        parts.values().forEach(t -> images.addAll(ChapterBundle.images(t)));
        List<Component> notes = new ArrayList<>();
        List<String> absent = new ArrayList<>();
        Map<String, Path> pictures = new LinkedHashMap<>();
        for (ChapterBundle.Image image : images) {
            Path p = imageFile(image.legacy(), image.file());
            if (Files.isRegularFile(p)) pictures.put("images/" + (image.legacy() ? "legacy/" : "pasted/") + image.file(), p);
            else absent.add(image.file());
        }
        if (!absent.isEmpty()) notes.add(tr("images_absent", String.join(", ", absent)));

        Path folder = exportFolder(file);
        Files.createDirectories(folder);
        Path zip = folder.resolve(name + ".zip");
        Path work = Files.createTempDirectory("qc-export");
        try (OutputStream os = Files.newOutputStream(zip); ZipOutputStream out = new ZipOutputStream(os)) {
            put(out, work, "manifest.snbt", manifest);
            for (var e : parts.entrySet()) put(out, work, e.getKey(), e.getValue());
            for (var e : pictures.entrySet()) {
                out.putNextEntry(new ZipEntry(e.getKey()));
                Files.copy(e.getValue(), out);
                out.closeEntry();
            }
        } finally {
            deleteTree(work);
        }
        return new Result(zip, chapter.id, notes);
    }

    // ------------------------------------------------------------------ import

    public static Result importChapter(ServerQuestFile file, String name, Mode mode) throws IOException, Refused {
        if (name.contains("/") || name.contains("\\") || name.contains("..")) throw new Refused("no_package", name);
        Path zip = exportFolder(file).resolve(name + ".zip");
        if (!Files.isRegularFile(zip)) throw new Refused("no_package", name);

        Path work = Files.createTempDirectory("qc-import");
        try {
            Map<String, CompoundTag> parts = new LinkedHashMap<>();
            Map<String, byte[]> pictures = new LinkedHashMap<>();
            unpack(zip, work, parts, pictures);
            CompoundTag manifest = parts.get("manifest.snbt"), data = parts.get("chapter.snbt");
            if (manifest == null || data == null || manifest.getInt("format") != FORMAT) throw new Refused("bad_package", name);
            if (!manifest.getString("minecraft").equals(gameVersion())) {
                throw new Refused("wrong_version", manifest.getString("minecraft"), gameVersion());
            }
            Long chapterId = NodeKeys.parseHex(manifest.getString("chapter"));
            if (chapterId == null) throw new Refused("bad_package", name);

            file.saveNow(); // nothing unsaved may overwrite what is written below
            return write(file, name, mode, manifest, parts, pictures, chapterId);
        } finally {
            deleteTree(work);
        }
    }

    private static Result write(ServerQuestFile file, String name, Mode mode, CompoundTag manifest,
                                Map<String, CompoundTag> parts, Map<String, byte[]> pictures, long chapterId)
            throws IOException, Refused {
        Path quests = file.getFolder();
        CompoundTag data = parts.get("chapter.snbt");
        CompoundTag clusters = parts.get("clusters.snbt");
        Set<Long> ids = ChapterBundle.definedIds(data, clusters);

        // what is being replaced
        Path oldFile = mode == Mode.REPLACE ? chapterFile(quests, chapterId) : null;
        CompoundTag oldData = oldFile == null ? null : read(oldFile);
        Set<Long> oldIds = oldData == null ? Set.of() : ChapterBundle.definedIds(oldData,
                readIfPresent(ClusterStorage.folder(quests).resolve(NodeKeys.hex(chapterId) + ".snbt")));

        if (mode == Mode.COPY) {
            Map<Long, Long> remap = new HashMap<>();
            Set<Long> taken = new HashSet<>(ids);
            for (long id : ids) {
                long next = file.newID();
                while (!taken.add(next)) next = file.newID();
                remap.put(id, next);
            }
            for (var e : parts.entrySet()) {
                if (e.getKey().equals("manifest.snbt") || e.getKey().startsWith("reward_tables/")) continue;
                ChapterBundle.remap(e.getValue(), remap);
            }
            chapterId = remap.get(chapterId);
            ids = ChapterBundle.definedIds(data, clusters);
        } else {
            for (long id : ids) {
                if (file.getBase(id) != null && !oldIds.contains(id)) {
                    throw new Refused(mode == Mode.NEW ? "exists" : "taken", name, NodeKeys.hex(id));
                }
            }
        }
        String hex = NodeKeys.hex(chapterId);
        List<Component> notes = new ArrayList<>();

        // references into parts of the other book that are not here
        Set<Long> own = ids, old = oldIds;
        var dropped = ChapterBundle.dropMissing(data, id -> own.contains(id) || file.getBase(id) != null && !old.contains(id));
        if (dropped.dependencies() > 0) notes.add(tr("dropped_dependencies", dropped.dependencies()));
        if (dropped.links() > 0) notes.add(tr("dropped_links", dropped.links()));

        // reward tables: one that is already here wins, it may be shared with other chapters
        Map<Path, CompoundTag> tables = new LinkedHashMap<>();
        Set<Long> translated = new HashSet<>(ids);
        List<CompoundTag> scanned = new ArrayList<>(List.of(data));
        for (var e : parts.entrySet()) {
            if (!e.getKey().startsWith("reward_tables/")) continue;
            CompoundTag table = e.getValue();
            Long id = NodeKeys.parseHex(table.getString("id"));
            if (id == null) continue;
            if (file.getBase(id) != null) {
                notes.add(tr("table_kept", baseName(Path.of(e.getKey()))));
                continue;
            }
            Path target = unused(quests.resolve("reward_tables"), baseName(Path.of(e.getKey())));
            tables.put(target, table);
            scanned.add(table);
            translated.add(id);
            table.getList("rewards", Tag.TAG_COMPOUND).forEach(r -> {
                Long entry = NodeKeys.parseHex(((CompoundTag) r).getString("id"));
                if (entry != null) translated.add(entry);
            });
        }

        // chapter group and position
        if (oldData != null) {
            data.putString("group", oldData.getString("group"));
            data.putInt("order_index", oldData.getInt("order_index"));
        } else {
            ChapterGroup group = findGroup(file, manifest);
            if (group == null) {
                notes.add(tr("group_absent", manifest.getString("group_title")));
                group = file.getDefaultChapterGroup();
            }
            data.putString("group", group.isDefaultGroup() ? "" : NodeKeys.hex(group.id));
            data.putInt("order_index", group.getChapters().size());
        }

        List<String> unknown = ChapterBundle.items(compound(scanned)).stream().filter(id -> {
            var rl = net.minecraft.resources.ResourceLocation.tryParse(id);
            return rl == null || !BuiltInRegistries.ITEM.containsKey(Rl.of(rl.getNamespace(), rl.getPath()));
        }).toList();
        if (!unknown.isEmpty()) notes.add(tr("unknown_items", String.join(", ", unknown)));

        // ---- read and merge every file first: one that cannot be read stops the import before anything is written
        Map<Path, CompoundTag> changes = new LinkedHashMap<>(); // null: the file goes away
        Path chapters = quests.resolve("chapters");
        Path target = oldFile != null ? oldFile : unused(chapters, safeName(manifest.getString("filename"), hex));
        data.putString("filename", baseName(target));
        changes.put(target, data);
        changes.putAll(tables);

        // translations
        Path lang = quests.resolve("lang");
        Set<String> locales = new java.util.LinkedHashSet<>();
        snbtFiles(lang).forEach(p -> locales.add(p.getFileName().toString()));
        parts.keySet().stream().filter(k -> k.startsWith("lang/")).forEach(k -> locales.add(k.substring(5)));
        for (String locale : locales) {
            Path p = lang.resolve(locale);
            CompoundTag table = Files.exists(p) ? read(p) : new SNBTCompoundTag();
            CompoundTag before = table.copy();
            ChapterBundle.removeTranslations(table, oldIds);
            CompoundTag part = parts.get("lang/" + locale);
            if (part != null) ChapterBundle.copyTranslations(part, translated, table);
            if (!table.equals(before)) changes.put(p, table);
        }

        // our per-chapter files, or none if the package has none
        changes.put(ClusterStorage.folder(quests).resolve(hex + ".snbt"), clusters);
        CompoundTag editor = parts.get("editor.snbt");
        if (editor != null) editor.putString("chapter", hex);
        changes.put(EditorStorage.folder(quests).resolve(hex + ".snbt"), editor);
        mergePresets(changes, EditorStorage.folder(quests).resolve(EditorStorage.BOOK_FILE), parts.get("presets.snbt"));
        mergeScoring(changes, ClusterStorage.folder(quests).resolve("scoring.snbt"), parts.get("scoring.snbt"), oldIds);
        mergeLimits(changes, ClusterStorage.folder(quests).resolve("limits.snbt"), parts.get("limits.snbt"), oldIds);

        // ---- everything is ready: back up the book, then write
        String backup = MigrationRunner.backup(quests, System.currentTimeMillis(), "import").getFileName().toString();
        notes.add(tr("backup", backup));
        for (var e : pictures.entrySet()) { // only adds files that are not there yet
            Path p = imageFile(e.getKey().startsWith("images/legacy/"), e.getKey().substring(e.getKey().lastIndexOf('/') + 1));
            if (Files.exists(p)) continue;
            Files.createDirectories(p.getParent());
            Files.write(p, e.getValue());
        }
        try {
            SafeFiles.writeAll(changes);
        } catch (SafeFiles.WriteFailed e) {
            QuestClustersEditor.LOGGER.error("Chapter import failed while writing", e);
            throw new Refused(e.undone ? "undone" : "half_done", e.file.getFileName().toString(), backup);
        }
        return new Result(target, chapterId, notes);
    }

    /** The group with the same id, else with the same title; the default group if the package had none. */
    private static ChapterGroup findGroup(ServerQuestFile file, CompoundTag manifest) {
        Long id = NodeKeys.parseHex(manifest.getString("group"));
        if (id == null) return file.getDefaultChapterGroup();
        ChapterGroup[] found = {null, null};
        file.forAllChapterGroups(g -> {
            if (g.isDefaultGroup()) return;
            if (g.id == id) found[0] = g;
            else if (g.getTitle().getString().equals(manifest.getString("group_title"))) found[1] = g;
        });
        return found[0] != null ? found[0] : found[1];
    }

    private static void mergePresets(Map<Path, CompoundTag> changes, Path bookFile, CompoundTag part) throws IOException, Refused {
        if (part == null) return;
        BookExtras book = new BookExtras();
        CompoundTag old = readIfPresent(bookFile);
        if (old != null) ExtrasNbt.readBook(old, book);
        boolean added = false;
        for (LinePreset p : ExtrasNbt.readPresets(part.getList("line_presets", Tag.TAG_COMPOUND))) {
            if (book.linePresets.size() < LinePreset.MAX && book.linePresets.stream().noneMatch(o -> o.id().equals(p.id()))) {
                book.linePresets.add(p);
                added = true;
            }
        }
        if (added) changes.put(bookFile, ExtrasNbt.writeBook(book, SNBTCompoundTag::new));
    }

    private static void mergeScoring(Map<Path, CompoundTag> changes, Path path, CompoundTag part, Set<Long> oldIds) throws IOException, Refused {
        CompoundTag root = readIfPresent(path);
        if (root == null && part == null) return;
        if (root == null) {
            root = new SNBTCompoundTag();
            root.putInt("version", 1);
        }
        ListTag merged = new ListTag();
        for (Tag t : root.getList("quests", Tag.TAG_COMPOUND)) {
            Long q = NodeKeys.parseHex(((CompoundTag) t).getString("quest"));
            if (q == null || !oldIds.contains(q)) merged.add(t);
        }
        if (part != null) merged.addAll(part.getList("quests", Tag.TAG_COMPOUND));
        root.put("quests", merged);
        changes.put(path, root);
    }

    /** The entries of limits.snbt for these objects ({@code keep}) or for all others; null if there are none. */
    private static CompoundTag filterLimits(CompoundTag limits, Set<Long> ids, boolean keep) {
        CompoundTag out = new SNBTCompoundTag();
        boolean any = false;
        for (String section : new String[]{"quests", "rewards", "batch"}) {
            CompoundTag from = limits.getCompound(section), to = new SNBTCompoundTag();
            for (String key : from.getAllKeys()) {
                Long id = NodeKeys.parseHex(key);
                if (id != null && ids.contains(id) == keep) to.put(key, from.get(key));
            }
            any |= !to.isEmpty();
            out.put(section, to);
        }
        ListTag personal = new ListTag();
        for (Tag t : limits.getList("personal", Tag.TAG_STRING)) {
            Long id = NodeKeys.parseHex(t.getAsString());
            if (id != null && ids.contains(id) == keep) personal.add(t);
        }
        any |= !personal.isEmpty();
        out.put("personal", personal);
        return any ? out : null;
    }

    private static void mergeLimits(Map<Path, CompoundTag> changes, Path path, CompoundTag part, Set<Long> oldIds) throws IOException, Refused {
        CompoundTag old = readIfPresent(path);
        if (part == null && (old == null || oldIds.isEmpty())) return;
        CompoundTag root = old == null ? null : filterLimits(old, oldIds, false);
        if (root == null) root = new SNBTCompoundTag();
        if (part != null) {
            for (String section : new String[]{"quests", "rewards", "batch"}) {
                CompoundTag to = root.contains(section) ? root.getCompound(section) : new SNBTCompoundTag();
                CompoundTag from = part.getCompound(section);
                for (String key : from.getAllKeys()) to.put(key, from.get(key));
                root.put(section, to);
            }
            ListTag personal = root.getList("personal", Tag.TAG_STRING);
            personal.addAll(part.getList("personal", Tag.TAG_STRING));
            root.put("personal", personal);
        }
        changes.put(path, root);
    }

    // ------------------------------------------------------------------ files

    private static String gameVersion() {
        return SharedConstants.getCurrentVersion().getName();
    }

    private static Path imageFile(boolean legacy, String name) {
        return FMLPaths.CONFIGDIR.get().resolve(legacy ? "quest_enhance/assets/quest_enhance/textures/ftb"
                : "quest_clusters_editor/assets/quest_clusters_editor/textures/pasted").resolve(name);
    }

    private static Path chapterFile(Path quests, long id) throws IOException, Refused {
        for (Path p : snbtFiles(quests.resolve("chapters"))) {
            Long found = NodeKeys.parseHex(read(p).getString("id"));
            if (found != null && found == id) return p;
        }
        return null;
    }

    private static List<Path> snbtFiles(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".snbt")).sorted().toList();
        }
    }

    private static CompoundTag read(Path p) throws Refused {
        try {
            return SafeFiles.parse(p);
        } catch (Exception e) {
            QuestClustersEditor.LOGGER.error("Could not read {}", p, e);
            throw new Refused("unreadable", p.getFileName().toString());
        }
    }

    private static CompoundTag readIfPresent(Path p) throws IOException, Refused {
        return Files.exists(p) ? read(p) : null;
    }

    private static CompoundTag compound(List<CompoundTag> tags) {
        CompoundTag all = new CompoundTag();
        for (int i = 0; i < tags.size(); i++) all.put("t" + i, tags.get(i));
        return all;
    }

    private static String baseName(Path p) {
        String n = p.getFileName().toString();
        return n.substring(0, n.lastIndexOf('.'));
    }

    private static String safeName(String name, String fallback) {
        return name.isEmpty() || name.contains("/") || name.contains("\\") || name.contains("..") ? fallback : name;
    }

    private static Path unused(Path dir, String name) {
        Path p = dir.resolve(name + ".snbt");
        for (int i = 2; Files.exists(p); i++) p = dir.resolve(name + "_" + i + ".snbt");
        return p;
    }

    private static void put(ZipOutputStream out, Path work, String entry, CompoundTag t) throws IOException {
        Path tmp = work.resolve("part.snbt");
        SafeFiles.tryWrite(tmp, t);
        out.putNextEntry(new ZipEntry(entry));
        Files.copy(tmp, out);
        out.closeEntry();
    }

    private static void unpack(Path zip, Path work, Map<String, CompoundTag> parts, Map<String, byte[]> pictures)
            throws IOException, Refused {
        long total = 0;
        try (InputStream is = Files.newInputStream(zip); ZipInputStream in = new ZipInputStream(is)) {
            byte[] buffer = new byte[8192];
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                String name = e.getName();
                if (e.isDirectory() || name.contains("..") || !ENTRY.matcher(name).matches()) continue;
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                for (int n = in.read(buffer); n > 0; n = in.read(buffer)) {
                    if ((total += n) > MAX_SIZE) throw new Refused("too_big");
                    bytes.write(buffer, 0, n);
                }
                if (name.startsWith("images/")) {
                    pictures.put(name, bytes.toByteArray());
                } else {
                    Path tmp = work.resolve("part.snbt");
                    Files.write(tmp, bytes.toByteArray());
                    parts.put(name, read(tmp));
                }
            }
        }
    }

    private static void deleteTree(Path dir) {
        try (Stream<Path> files = Files.walk(dir)) {
            files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
        }
    }
}
