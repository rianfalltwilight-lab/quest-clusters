package com.questclusters.editor.server;

import com.questclusters.platform.Ftbq;
import com.questclusters.api.QuestBookHooks;
import com.questclusters.editor.QuestClustersEditor;
import com.questclusters.editor.data.BookExtras;
import com.questclusters.editor.data.CanvasElement;
import com.questclusters.editor.data.ExtrasNbt;
import com.questclusters.editor.data.ExtrasPruner;
import com.questclusters.editor.data.HeldExtras;
import com.questclusters.editor.data.NodeKeys;
import com.questclusters.editor.net.EditorNetwork;
import com.questclusters.server.BookHealth;
import dev.ftb.mods.ftbquests.quest.BaseQuestFile;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.ChapterImage;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.QuestLink;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Server copy of the editor data: loaded with the quest book, pruned and saved with it, synced to players. */
public final class ServerEditor implements QuestBookHooks.Listener {
    public static final ServerEditor INSTANCE = new ServerEditor();
    private static BookExtras book = new BookExtras();
    /** Data of chapters FTB Quests could not load. */
    private static HeldExtras held = new HeldExtras();
    /** Brings data back with its objects (undo of a delete or move). */
    private static final ExtrasPruner PRUNER = new ExtrasPruner();
    private static boolean dirty;
    private static CompoundTag syncCache;
    private static int pruneCountdown;

    private ServerEditor() {
    }

    public static BookExtras book() {
        return book;
    }

    /** Replace/mark after a change: saved with the book, re-sent to everybody. */
    public static void changed(ServerQuestFile file) {
        dirty = true;
        syncCache = null;
        file.markDirty();
        if (file.server != null) {
            file.server.getPlayerList().getPlayers().forEach(ServerEditor::send);
        }
    }

    public static Path questsFolder(ServerQuestFile file) {
        return file.getFolder();
    }

    @Override
    public void loaded(ServerQuestFile file) {
        Map<Long, Long> home = new HashMap<>();
        book = EditorStorage.load(questsFolder(file), home);
        ExtrasPruner.Objects objects = objects(file);
        held = BookHealth.complete() ? new HeldExtras()
                : HeldExtras.take(book, home, objects::chapter, objects::quest, objects::image);
        PRUNER.clear();
        dirty = PRUNER.prune(book, objects, false, 0L);
        syncCache = null;
        QuestClustersEditor.LOGGER.info("Editor data loaded: {} chapters, {} quests", book.chapters.size(), book.quests.size());
        if (file.server != null) {
            file.server.getPlayerList().getPlayers().forEach(ServerEditor::send);
        }
    }

    @Override
    public void saving(ServerQuestFile file) {
        dirty |= prune(file);
        if (dirty) {
            dirty = !EditorStorage.save(questsFolder(file), book, held, id -> chapterOf(file, id));
        }
    }

    @Override
    public void unloaded() {
        book = new BookExtras();
        held = new HeldExtras();
        PRUNER.clear();
        dirty = false;
        syncCache = null;
    }

    @Override
    public void login(ServerPlayer player) {
        send(player);
    }

    @Override
    public void tick(ServerQuestFile file) {
        if (++pruneCountdown >= 20) { // objects deleted (or brought back) in game: their data follows within a second
            pruneCountdown = 0;
            if (prune(file)) {
                changed(file);
            }
        }
    }

    /** Actions with a history label (anything else is shown as a generic edit). */
    private static final java.util.Set<String> ACTIONS = java.util.Set.of("chapter_background", "sidebar_background",
            "quest_background", "view_background", "prerequisites", "decorative_line", "hidden_line", "scroll_paging",
            "box_select", "line_presets", "line_preset", "eyedropper_style");

    /** A change requested by an editor in game: checked, then applied. Whatever it changes is one undo step. */
    public static void handleEdit(ServerPlayer player, String action, CompoundTag data) {
        var file = Ftbq.server().orElse(null);
        if (file == null || file.isLoading()) return;
        if (!Ftbq.canEdit(player)) {
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable("quest_clusters_editor.error.no_permission")
                    .withStyle(net.minecraft.ChatFormatting.RED), false);
            return;
        }
        com.questclusters.platform.History.step(file, () -> {
            switch (action) {
                case ChapterRefactor.ACTION_CUT_MOVE -> ChapterRefactor.handleCutMove(player, file, data);
                case ChapterRefactor.ACTION_MOD_ARCHIVE -> ChapterRefactor.handleModArchive(player, file, data);
                case DirectoryAndReplaceServer.ACTION_DIRECTORY -> DirectoryAndReplaceServer.handleDirectory(player, file, data);
                case DirectoryAndReplaceServer.ACTION_BATCH_REPLACE -> DirectoryAndReplaceServer.handleBatchReplace(player, file, data);
                case DirectoryAndReplaceServer.ACTION_TEXTS -> DirectoryAndReplaceServer.handleTexts(player, file, data);
                case SelectionServer.ACTION_MOVE -> SelectionServer.move(file, data);
                case SelectionServer.ACTION_PASTE -> SelectionServer.paste(player, file, data);
                case SelectionServer.ACTION_QUESTS -> SelectionServer.editQuests(file, data);
                default -> {
                    if (!applyPatch(file, action, data)) {
                        QuestClustersEditor.LOGGER.warn("Rejected malformed editor change from {}", player.getGameProfile().getName());
                    }
                }
            }
        });
    }

    /** False if the data makes no sense. */
    static boolean applyPatch(ServerQuestFile file, String action, CompoundTag data) {
        com.questclusters.editor.data.EditorPatch patch = com.questclusters.editor.data.EditorPatch.read(data);
        if (patch == null || patch.isEmpty()) return false;
        // only objects that exist, of the right kind
        patch.chapters.keySet().removeIf(id -> !(file.getBase(id) instanceof Chapter));
        patch.quests.keySet().removeIf(id -> !(file.getBase(id) instanceof Quest));
        patch.images.keySet().removeIf(id -> com.questclusters.platform.Ftbq.image(file, id) == null);
        patch.chapters.forEach((id, c) -> c.prerequisites.removeIf(q -> !(file.getBase(q) instanceof Quest quest) || quest.getChapter().id == id));
        if (patch.isEmpty()) return true;
        String a = ACTIONS.contains(action) ? action : "edit";
        com.questclusters.platform.History.record(file, new EditorChangeEvent(patch, patch.snapshot(book), a));
        return true;
    }

    /**
     * Applies a change or its undo. Nothing is pruned here: one undo step can bring back lines first and the quests
     * they connect after that. The next prune (within a second, and before saving) sees the finished step.
     */
    static void applyRaw(ServerQuestFile file, com.questclusters.editor.data.EditorPatch patch) {
        patch.applyTo(book);
        changed(file);
    }

    static void send(ServerPlayer p) {
        if (syncCache == null) {
            syncCache = ExtrasNbt.writeAll(book);
        }
        EditorNetwork.send(p, syncCache);
    }

    private static long chapterOf(BaseQuestFile file, long id) {
        if (file.getBase(id) instanceof Quest q) return q.getChapter().id;
        ChapterImage img = com.questclusters.platform.Ftbq.image(file, id);
        return img != null ? img.getChapter().id : 0L;
    }

    /** Puts back data whose objects returned, drops data of objects that are gone. True if anything changed. */
    static boolean prune(BaseQuestFile file) {
        ExtrasPruner.Objects objects = objects(file);
        long now = System.currentTimeMillis();
        boolean changed = PRUNER.restore(book, objects, now);
        changed |= PRUNER.prune(book, objects, true, now);
        if (changed) syncCache = null;
        return changed;
    }

    private static ExtrasPruner.Objects objects(BaseQuestFile file) {
        return new ExtrasPruner.Objects() {
            public boolean chapter(long id) {
                return file.getBase(id) instanceof Chapter;
            }

            public boolean quest(long id) {
                return file.getBase(id) instanceof Quest;
            }

            public boolean image(long id) {
                return com.questclusters.platform.Ftbq.image(file, id) != null;
            }

            public Set<String> nodes(long chapter) {
                return nodesOf((Chapter) file.getBase(chapter));
            }
        };
    }

    /** Every node key that exists on a chapter's canvas. */
    public static Set<String> nodesOf(Chapter chapter) {
        Set<String> out = new HashSet<>();
        for (Quest q : chapter.getQuests()) out.add(NodeKeys.quest(q.id));
        for (QuestLink l : chapter.getQuestLinks()) out.add(NodeKeys.link(l.id));
        for (ChapterImage img : chapter.getImages()) {
            if (CanvasElement.parse(com.questclusters.platform.Ftbq.clickData(img)) instanceof CanvasElement.Anchor a && a.nodeKey() != null) {
                out.add(a.nodeKey());
            }
        }
        return out;
    }
}
