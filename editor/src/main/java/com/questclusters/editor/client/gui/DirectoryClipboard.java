package com.questclusters.editor.client.gui;

import com.questclusters.editor.client.EditorActions;
import com.questclusters.editor.server.DirectoryAndReplaceServer;
import dev.ftb.mods.ftblibrary.config.ConfigGroup;
import dev.ftb.mods.ftblibrary.config.ui.EditConfigScreen;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.ChapterGroup;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Edit-mode multi-selection and directory cut-and-paste clipboard for {@code ChapterPanel} in the left sidebar:
 * <ul>
 *   <li>{@code Ctrl+Click} / {@code Shift+Click} on chapters in the left sidebar toggles or range-selects chapters.</li>
 *   <li>Right-clicking any selected chapter can cut all selected chapters, move them into an existing
 *       {@link ChapterGroup}, or bundle them into a newly created {@link ChapterGroup}.</li>
 *   <li>Right-clicking any {@link ChapterGroup} header pastes cut chapters or sorts that group's chapters A–Z.</li>
 * </ul>
 */
public final class DirectoryClipboard {
    private static final Set<Long> SELECTED = new LinkedHashSet<>();
    private static final List<Long> CUT = new ArrayList<>();
    private static long lastClickedId;

    private DirectoryClipboard() {
    }

    public static void clear() {
        SELECTED.clear();
        CUT.clear();
        lastClickedId = 0L;
    }

    private static void prune() {
        ClientQuestFile file = ClientQuestFile.INSTANCE;
        if (file == null) return;
        SELECTED.removeIf(id -> file.getChapter(id) == null);
        CUT.removeIf(id -> file.getChapter(id) == null);
    }

    public static boolean isSelected(long chapterId) {
        return SELECTED.contains(chapterId);
    }

    public static boolean isCut(long chapterId) {
        return CUT.contains(chapterId);
    }

    public static int selectedCount() {
        prune();
        return SELECTED.size();
    }

    public static boolean hasCut() {
        prune();
        return !CUT.isEmpty();
    }

    public static int cutCount() {
        prune();
        return CUT.size();
    }

    public static List<Long> selectedIds() {
        prune();
        return List.copyOf(SELECTED);
    }

    public static void toggleSelect(Chapter ch, boolean shift) {
        if (ch == null) return;
        prune();
        if (shift && lastClickedId != 0L && ClientQuestFile.INSTANCE != null) {
            List<Long> flat = new ArrayList<>();
            for (ChapterGroup cg : ClientQuestFile.INSTANCE.getChapterGroups()) {
                for (Chapter c : cg.getChapters()) flat.add(c.id);
            }
            int a = flat.indexOf(lastClickedId);
            int b = flat.indexOf(ch.id);
            if (a >= 0 && b >= 0) {
                int lo = Math.min(a, b), hi = Math.max(a, b);
                for (int i = lo; i <= hi; i++) SELECTED.add(flat.get(i));
                lastClickedId = ch.id;
                return;
            }
        }
        if (!SELECTED.remove(ch.id)) {
            SELECTED.add(ch.id);
        }
        lastClickedId = ch.id;
    }

    /** If {@code clicked} is part of the multi-selection, returns all selected chapter IDs; otherwise just {@code clicked}. */
    public static List<Long> targetChapters(Chapter clicked) {
        prune();
        if (clicked != null && SELECTED.contains(clicked.id)) {
            return List.copyOf(SELECTED);
        }
        if (clicked != null) {
            return List.of(clicked.id);
        }
        return List.copyOf(SELECTED);
    }

    public static void cutChapters(List<Long> chapterIds) {
        if (chapterIds == null || chapterIds.isEmpty()) return;
        CUT.clear();
        for (long id : chapterIds) {
            if (!CUT.contains(id)) CUT.add(id);
        }
        SELECTED.clear();
        var player = Minecraft.getInstance().player;
        if (player != null) {
            player.displayClientMessage(Component.translatable("quest_clusters_editor.directory.cut_staged",
                    CUT.size()).withStyle(ChatFormatting.YELLOW), true);
        }
    }

    public static void pasteCutIntoGroup(long targetGroupId) {
        prune();
        if (CUT.isEmpty()) return;
        moveChaptersToGroup(List.copyOf(CUT), targetGroupId);
        CUT.clear();
    }

    public static void moveChaptersToGroup(List<Long> chapterIds, long targetGroupId) {
        if (chapterIds == null || chapterIds.isEmpty()) return;
        CompoundTag req = new CompoundTag();
        req.putLong("target_group", targetGroupId);
        req.putLongArray("move_chapters", chapterIds.stream().mapToLong(Long::longValue).toArray());
        req.putBoolean("notify", true);
        EditorActions.send(DirectoryAndReplaceServer.ACTION_DIRECTORY, req);
        chapterIds.forEach(SELECTED::remove);
        chapterIds.forEach(CUT::remove);
    }

    public static void promptNewGroupFrom(QuestScreen screen, List<Long> chapterIds) {
        String[] title = {""};
        ConfigGroup cfg = new ConfigGroup("quest_clusters_editor.new_chapter_group", accepted -> {
            EditorActions.reopen(screen);
            if (accepted && !title[0].isBlank()) {
                CompoundTag req = new CompoundTag();
                req.putString("new_group_title", title[0].strip());
                if (chapterIds != null && !chapterIds.isEmpty()) {
                    req.putLongArray("move_chapters", chapterIds.stream().mapToLong(Long::longValue).toArray());
                    chapterIds.forEach(SELECTED::remove);
                    chapterIds.forEach(CUT::remove);
                }
                req.putBoolean("notify", true);
                EditorActions.send(DirectoryAndReplaceServer.ACTION_DIRECTORY, req);
            }
        });
        cfg.addString("title", title[0], v -> title[0] = v, "");
        new EditConfigScreen(cfg).openGui();
    }

    public static void sortGroupAZ(ChapterGroup group) {
        if (group == null || group.getChapters().size() < 2) return;
        List<Chapter> sorted = new ArrayList<>(group.getChapters());
        sorted.sort(Comparator.comparing(c -> c.getTitle().getString(), String.CASE_INSENSITIVE_ORDER));
        CompoundTag gt = new CompoundTag();
        gt.putLong("id", group.isDefaultGroup() ? 0L : group.id);
        gt.putLongArray("chapters", sorted.stream().mapToLong(c -> c.id).toArray());
        ListTag list = new ListTag();
        list.add(gt);
        CompoundTag req = new CompoundTag();
        req.put("groups", list);
        req.putBoolean("notify", true);
        EditorActions.send(DirectoryAndReplaceServer.ACTION_DIRECTORY, req);
    }
}
