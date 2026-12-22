package com.questclusters.editor.client;

import com.questclusters.platform.Net;
import com.questclusters.editor.data.BookExtras;
import com.questclusters.editor.data.ChapterExtras;
import com.questclusters.editor.data.EditorPatch;
import com.questclusters.editor.data.QuestExtras;
import com.questclusters.editor.net.EditorNetwork;
import com.questclusters.editor.server.SelectionServer;
import dev.ftb.mods.ftblibrary.config.ImageResourceConfig;
import dev.ftb.mods.ftblibrary.config.ui.resource.SelectImageResourceScreen;
import dev.ftb.mods.ftblibrary.ui.misc.SimpleToast;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.Chapter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/** Builds editor changes and sends them; the server validates, records an undo step and syncs everyone. */
public final class EditorActions {
    private EditorActions() {
    }

    /**
     * Applied to the local copy at once (so a second edit sent before the server answers builds on the first), then
     * sent; the server's sync replaces the local copy with the authoritative result (or reverts a rejected edit).
     */
    public static void send(String action, EditorPatch patch) {
        if (!patch.isEmpty() && send(new EditorNetwork.Edit(action, patch.write()))) {
            patch.applyTo(ClientEditor.book());
        }
    }

    /** False if it was not sent. */
    public static boolean send(String action, CompoundTag rawPayload) {
        return rawPayload != null && !rawPayload.isEmpty() && send(new EditorNetwork.Edit(action, rawPayload));
    }

    /** Moves objects within their chapter, in one undo step. */
    public static void move(Chapter chapter, Map<Long, double[]> positions) {
        if (positions.isEmpty()) return;
        ListTag xy = new ListTag();
        positions.values().forEach(p -> {
            xy.add(DoubleTag.valueOf(p[0]));
            xy.add(DoubleTag.valueOf(p[1]));
        });
        CompoundTag req = new CompoundTag();
        req.putLong("chapter", chapter.id);
        req.putLongArray("ids", List.copyOf(positions.keySet()));
        req.put("positions", xy);
        send(SelectionServer.ACTION_MOVE, req);
    }

    /**
     * Changes saved data of quests, and what the editor keeps about them, in one undo step.
     *
     * @param set    entries every quest gets
     * @param remove entries every quest loses
     */
    public static void editQuestData(Collection<Long> ids, CompoundTag set, Collection<String> remove, EditorPatch patch) {
        ListTag keys = new ListTag();
        remove.forEach(k -> keys.add(StringTag.valueOf(k)));
        CompoundTag req = new CompoundTag();
        req.putLongArray("ids", List.copyOf(ids));
        req.put("set", set);
        req.put("remove", keys);
        if (!patch.isEmpty()) req.put("patch", patch.write());
        if (send(SelectionServer.ACTION_QUESTS, req)) patch.applyTo(ClientEditor.book());
    }

    /** False, and a message for the player, if the change is more than the server takes in one go. */
    private static boolean send(EditorNetwork.Edit edit) {
        if (!EditorNetwork.fits(edit)) {
            SimpleToast.error(Component.translatable("quest_clusters_editor.edit.too_big"),
                    Component.translatable("quest_clusters_editor.edit.too_big.hint"));
            return false;
        }
        Net.sendToServer(edit);
        return true;
    }

    public static void editChapter(String action, long chapterId, Consumer<ChapterExtras> edit) {
        ChapterExtras c = ClientEditor.book().chapter(chapterId).copy();
        edit.accept(c);
        EditorPatch p = new EditorPatch();
        p.chapters.put(chapterId, c);
        send(action, p);
    }

    public static void editQuests(String action, Collection<Long> ids, UnaryOperator<QuestExtras> edit) {
        BookExtras b = ClientEditor.book();
        EditorPatch p = new EditorPatch();
        for (long id : ids) p.quests.put(id, edit.apply(b.quest(id)));
        send(action, p);
    }

    public static void setSidebar(String location) {
        EditorPatch p = new EditorPatch();
        p.sidebar = location;
        send("sidebar_background", p);
    }

    public static void setExcluded(Collection<Long> imageIds, boolean excluded) {
        EditorPatch p = new EditorPatch();
        imageIds.forEach(id -> p.images.put(id, excluded));
        send("box_select", p);
    }

    /** FTB Library's image picker (the one chapter images use); "none" clears. Returns to the quest screen. */
    public static void pickImage(QuestScreen screen, String current, Consumer<String> onPicked) {
        pickImage(screen, current, onPicked, () -> reopen(screen));
    }

    /** As above, but {@code back} reopens whatever screen the picker was opened from (before {@code onPicked}). */
    public static void pickImage(QuestScreen screen, String current, Consumer<String> onPicked, Runnable back) {
        ImageResourceConfig cfg = new ImageResourceConfig();
        //? if neoforge {
        cfg.withAllowEmpty(true);
        //?} else {
        /*cfg.setAllowEmpty(true);
        *///?}
        ResourceLocation rl = current.isEmpty() ? null : ResourceLocation.tryParse(current);
        cfg.setValue(rl == null ? ImageResourceConfig.NONE : rl);
        new SelectImageResourceScreen(cfg, accepted -> {
            back.run();
            if (accepted) {
                ResourceLocation v = cfg.getValue();
                onPicked.accept(v == null || v.equals(ImageResourceConfig.NONE) ? "" : v.toString());
            }
        }).openGui();
    }

    public static void reopen(QuestScreen screen) {
        if (screen != null) screen.openGui();
        else ClientQuestFile.openGui();
    }
}
