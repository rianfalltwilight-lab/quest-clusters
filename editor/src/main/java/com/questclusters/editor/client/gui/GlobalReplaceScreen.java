package com.questclusters.editor.client.gui;

import com.questclusters.client.ClientClusters;
import com.questclusters.client.gui.ClusterIcon;
import com.questclusters.data.QuestCluster;
import com.questclusters.editor.client.EditorActions;
import com.questclusters.editor.data.BatchReplaceEngine;
import com.questclusters.editor.mixin.QuestObjectIconAccessor;
import com.questclusters.editor.server.DirectoryAndReplaceServer;
import com.questclusters.mixin.client.QuestScreenAccessor;
import com.questclusters.platform.Rl;
import dev.ftb.mods.ftblibrary.config.ItemStackConfig;
import dev.ftb.mods.ftblibrary.config.ui.resource.SelectItemStackScreen;
import dev.ftb.mods.ftblibrary.icon.Icon;
import dev.ftb.mods.ftblibrary.icon.Icons;
import dev.ftb.mods.ftblibrary.icon.ItemIcon;
import dev.ftb.mods.ftblibrary.ui.BaseScreen;
import dev.ftb.mods.ftblibrary.ui.Theme;
import dev.ftb.mods.ftblibrary.ui.input.Key;
import dev.ftb.mods.ftblibrary.ui.input.KeyModifiers;
import dev.ftb.mods.ftblibrary.ui.input.MouseButton;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.QuestObjectBase;
import dev.ftb.mods.ftbquests.quest.loot.RewardTable;
import dev.ftb.mods.ftbquests.quest.reward.ItemReward;
import dev.ftb.mods.ftbquests.quest.reward.Reward;
import dev.ftb.mods.ftbquests.quest.task.ItemTask;
import dev.ftb.mods.ftbquests.quest.task.Task;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * Global & Chapter-Scoped Batch Find & Replace Workbench:
 * <ul>
 *   <li><b>Text Mode</b>: live before/after diff preview & replacement across quest/chapter/task titles, quest
 *       subtitles, multiline quest descriptions, and {@link QuestCluster} titles/subtitles.</li>
 *   <li><b>Item ID Mode</b>: live preview & registry-validated item replacement across {@link ItemTask}s,
 *       {@link ItemReward}s, {@link RewardTable} weighted rewards, quest/chapter custom icons, and cluster title icons
 *       ({@code item:...}), with built-in {@link SelectItemStackScreen} pickers.</li>
 * </ul>
 * Automatically creates a timestamped zip backup of the quest book on the server prior to writing changes.
 */
public final class GlobalReplaceScreen extends BaseScreen {
    private static final int ROW_H = 16;

    /** Last opened instance for deterministic in-game self-testing. */
    public static GlobalReplaceScreen last;

    public record PreviewHit(long chapterId, long questId, Icon icon, String location, String kind,
                             String before, String after, int count) {
    }

    private final QuestScreen questScreen;
    private final Chapter currentChapter;

    private boolean itemMode;
    private boolean bookScope = true;
    private int focusedBox = 0; // 0 = find/oldItem, 1 = replace/newItem, -1 = none

    // Text mode inputs & options
    private String findText = "";
    private String replaceText = "";
    private boolean doTitle = true;
    private boolean doSubtitle = true;
    private boolean doDesc = true;
    private boolean doClusters = true;
    private boolean caseSensitive = false;

    // Item mode inputs & options
    private String oldItemText = "";
    private String newItemText = "";
    private boolean doTasks = true;
    private boolean doRewards = true;
    private boolean doTables = true;
    private boolean doIcons = true;

    private final List<PreviewHit> preview = new ArrayList<>();
    private int totalMatches;
    private int scrollRow;

    private final int[] BTN_CLOSE = new int[4];
    private final int[] TAB_TEXT = new int[4];
    private final int[] TAB_ITEM = new int[4];
    private final int[] SCOPE_CHAPTER = new int[4];
    private final int[] SCOPE_BOOK = new int[4];

    private final int[] BOX_FIRST = new int[4];
    private final int[] BOX_SECOND = new int[4];
    private final int[] BTN_PICK_OLD = new int[4];
    private final int[] BTN_PICK_NEW = new int[4];
    private final int[] BTN_SWAP = new int[4];

    private final int[][] OPT_BOXES = new int[5][4];
    private final int[] ACT_EXECUTE = new int[4];

    private int listX, listY, listW, listH, listRowsCap;

    public GlobalReplaceScreen(QuestScreen questScreen, boolean startInItemMode) {
        this.questScreen = questScreen;
        this.currentChapter = ((QuestScreenAccessor) questScreen).quest_clusters$getSelectedChapter();
        this.itemMode = startInItemMode;
        this.bookScope = this.currentChapter == null;
        // Pre-populate bookScope = true by default for global replace convenience
        this.bookScope = true;
        rebuildPreview();
        last = this;
    }

    public List<PreviewHit> preview() {
        return preview;
    }

    public int totalMatches() {
        return totalMatches;
    }

    public void configureTextMode(boolean entireBook, String find, String replace, boolean caseSens) {
        this.itemMode = false;
        this.bookScope = entireBook || currentChapter == null;
        this.findText = find == null ? "" : find;
        this.replaceText = replace == null ? "" : replace;
        this.caseSensitive = caseSens;
        this.scrollRow = 0;
        rebuildPreview();
    }

    public void configureItemMode(boolean entireBook, String oldItemId, String newItemId) {
        this.itemMode = true;
        this.bookScope = entireBook || currentChapter == null;
        this.oldItemText = oldItemId == null ? "" : oldItemId;
        this.newItemText = newItemId == null ? "" : newItemId;
        this.scrollRow = 0;
        rebuildPreview();
    }

    public void rebuildPreview() {
        preview.clear();
        totalMatches = 0;
        ClientQuestFile file = ClientQuestFile.INSTANCE;
        if (file == null) return;

        Chapter scope = (!bookScope && currentChapter != null) ? currentChapter : null;
        List<Chapter> chapters = scope != null ? List.of(scope) : file.getAllChapters();

        if (!itemMode) {
            if (findText.isEmpty()) return;
            String kChTitle = kind("chapter_title");
            String kTitle = kind("title");
            String kSubtitle = kind("subtitle");
            String kTaskTitle = kind("task_title");
            String kClTitle = kind("cluster_title");
            String kClSub = kind("cluster_subtitle");
            for (Chapter ch : chapters) {
                String chName = ch.getTitle().getString();
                if (scope == null && doTitle && !ch.getRawTitle().isEmpty()) {
                    var r = BatchReplaceEngine.replaceText(ch.getRawTitle(), findText, replaceText, caseSensitive);
                    if (r.replacements() > 0) {
                        addHit(ch.id, 0L, ch.getIcon(), chName, kChTitle, ch.getRawTitle(), r.text(), r.replacements());
                    }
                }
                for (Quest q : ch.getQuests()) {
                    String qLoc = chName + " › " + q.getTitle().getString();
                    if (doTitle && !q.getRawTitle().isEmpty()) {
                        var r = BatchReplaceEngine.replaceText(q.getRawTitle(), findText, replaceText, caseSensitive);
                        if (r.replacements() > 0) {
                            addHit(ch.id, q.id, q.getIcon(), qLoc, kTitle, q.getRawTitle(), r.text(), r.replacements());
                        }
                    }
                    if (doSubtitle && !q.getRawSubtitle().isEmpty()) {
                        var r = BatchReplaceEngine.replaceText(q.getRawSubtitle(), findText, replaceText, caseSensitive);
                        if (r.replacements() > 0) {
                            addHit(ch.id, q.id, q.getIcon(), qLoc, kSubtitle, q.getRawSubtitle(), r.text(), r.replacements());
                        }
                    }
                    if (doDesc) {
                        List<String> lines = q.getRawDescription();
                        for (int i = 0; i < lines.size(); i++) {
                            var r = BatchReplaceEngine.replaceText(lines.get(i), findText, replaceText, caseSensitive);
                            if (r.replacements() > 0) {
                                addHit(ch.id, q.id, q.getIcon(), qLoc, kind("desc", i + 1), lines.get(i), r.text(), r.replacements());
                            }
                        }
                    }
                    if (doTitle) {
                        for (Task t : q.getTasks()) {
                            if (!t.getRawTitle().isEmpty()) {
                                var r = BatchReplaceEngine.replaceText(t.getRawTitle(), findText, replaceText, caseSensitive);
                                if (r.replacements() > 0) {
                                    addHit(ch.id, q.id, t.getIcon(), qLoc, kTaskTitle, t.getRawTitle(), r.text(), r.replacements());
                                }
                            }
                        }
                    }
                }
            }
            if (doClusters) {
                for (QuestCluster c : ClientClusters.store().all()) {
                    if (scope != null && c.chapterId() != scope.id) continue;
                    Chapter ch = file.getChapter(c.chapterId());
                    String loc = (ch != null ? ch.getTitle().getString() : "") + " › [" + c.title() + "]";
                    if (doTitle && !c.title().isEmpty()) {
                        var r = BatchReplaceEngine.replaceText(c.title(), findText, replaceText, caseSensitive);
                        if (r.replacements() > 0) {
                            addHit(c.chapterId(), 0L, ClusterIcon.asFtbIcon(c), loc, kClTitle, c.title(), r.text(), r.replacements());
                        }
                    }
                    if (doSubtitle && !c.subtitle().isEmpty()) {
                        var r = BatchReplaceEngine.replaceText(c.subtitle(), findText, replaceText, caseSensitive);
                        if (r.replacements() > 0) {
                            addHit(c.chapterId(), 0L, ClusterIcon.asFtbIcon(c), loc, kClSub, c.subtitle(), r.text(), r.replacements());
                        }
                    }
                }
            }
        } else {
            String oldNorm = BatchReplaceEngine.normalizeItemId(oldItemText);
            String newNorm = BatchReplaceEngine.normalizeItemId(newItemText);
            if (oldNorm.isEmpty() || resolveItem(oldNorm).isEmpty()) return;
            String targetLabel = newNorm.isEmpty() ? "?" : newNorm;
            String kChIcon = kind("chapter_icon");
            String kQIcon = kind("quest_icon");
            String kClIcon = kind("cluster_icon");

            for (Chapter ch : chapters) {
                String chName = ch.getTitle().getString();
                if (doIcons && matchesItem(rawIconOf(ch), oldNorm)) {
                    addHit(ch.id, 0L, ch.getIcon(), chName, kChIcon, oldNorm, targetLabel, 1);
                }
                for (Quest q : ch.getQuests()) {
                    String qLoc = chName + " › " + q.getTitle().getString();
                    if (doIcons && matchesItem(rawIconOf(q), oldNorm)) {
                        addHit(ch.id, q.id, q.getIcon(), qLoc, kQIcon, oldNorm, targetLabel, 1);
                    }
                    if (doTasks) {
                        for (Task t : q.getTasks()) {
                            if (t instanceof ItemTask it && matchesItem(it.getItemStack(), oldNorm)) {
                                addHit(ch.id, q.id, t.getIcon(), qLoc, kind("item_task", it.getMaxProgress()), oldNorm, targetLabel, 1);
                            }
                        }
                    }
                    if (doRewards) {
                        for (Reward r : q.getRewards()) {
                            if (r instanceof ItemReward ir && matchesItem(ir.getItem(), oldNorm)) {
                                addHit(ch.id, q.id, r.getIcon(), qLoc, kind("item_reward", ir.getCount()), oldNorm, targetLabel, 1);
                            }
                        }
                    }
                }
            }
            if (doTables && scope == null) {
                for (RewardTable table : file.getRewardTables()) {
                    for (var wr : table.getWeightedRewards()) {
                        if (wr.getReward() instanceof ItemReward ir && matchesItem(ir.getItem(), oldNorm)) {
                            addHit(0L, 0L, table.getIcon(), table.getTitle().getString(),
                                    kind("reward_table", ir.getCount()), oldNorm, targetLabel, 1);
                        }
                    }
                }
            }
            if (doIcons) {
                for (QuestCluster c : ClientClusters.store().all()) {
                    if (scope != null && c.chapterId() != scope.id) continue;
                    String nextIcon = BatchReplaceEngine.replaceClusterIconItem(c.style().icon(), oldNorm, targetLabel);
                    if (nextIcon != null) {
                        Chapter ch = file.getChapter(c.chapterId());
                        String loc = (ch != null ? ch.getTitle().getString() : "") + " › [" + c.title() + "]";
                        addHit(c.chapterId(), 0L, ClusterIcon.asFtbIcon(c), loc, kClIcon, oldNorm, targetLabel, 1);
                    }
                }
            }
        }
    }

    private static String kind(String sub, Object... args) {
        return Component.translatable("quest_clusters_editor.replace.kind_" + sub, args).getString();
    }

    private void addHit(long chapterId, long questId, Icon icon, String loc, String kind, String before, String after, int count) {
        totalMatches += count;
        if (preview.size() < 250) {
            preview.add(new PreviewHit(chapterId, questId, icon == null ? Icons.NOTES : icon, loc, kind, before, after, count));
        }
    }

    public boolean canExecute() {
        if (totalMatches <= 0) return false;
        if (!itemMode) return !findText.isEmpty() && !findText.equals(replaceText);
        String oldNorm = BatchReplaceEngine.normalizeItemId(oldItemText);
        String newNorm = BatchReplaceEngine.normalizeItemId(newItemText);
        return !oldNorm.isEmpty() && !newNorm.isEmpty() && !oldNorm.equals(newNorm) && !resolveItem(newNorm).isEmpty();
    }

    public void executeReplace() {
        if (!canExecute()) return;
        CompoundTag req = new CompoundTag();
        req.putString("mode", itemMode ? "item" : "text");
        req.putLong("scope_chapter", (!bookScope && currentChapter != null) ? currentChapter.id : 0L);
        if (!itemMode) {
            req.putString("find", findText);
            req.putString("replace", replaceText);
            req.putBoolean("case_sensitive", caseSensitive);
            req.putBoolean("do_title", doTitle);
            req.putBoolean("do_subtitle", doSubtitle);
            req.putBoolean("do_desc", doDesc);
            req.putBoolean("do_clusters", doClusters);
            req.putString("locale", Minecraft.getInstance().getLanguageManager().getSelected());
        } else {
            req.putString("old_item", BatchReplaceEngine.normalizeItemId(oldItemText));
            req.putString("new_item", BatchReplaceEngine.normalizeItemId(newItemText));
            req.putBoolean("do_tasks", doTasks);
            req.putBoolean("do_rewards", doRewards);
            req.putBoolean("do_tables", doTables);
            req.putBoolean("do_icons", doIcons);
        }
        EditorActions.send(DirectoryAndReplaceServer.ACTION_BATCH_REPLACE, req);
    }

    @Override
    public boolean onInit() {
        int sw = getScreen().getGuiScaledWidth();
        int sh = getScreen().getGuiScaledHeight();
        setWidth(Math.min(430, Math.max(300, sw - 16)));
        setHeight(Math.min(252, Math.max(188, sh - 18)));
        return true;
    }

    @Override
    public void addWidgets() {
    }

    @Override
    public void drawBackground(GuiGraphics g, Theme theme, int x, int y, int w, int h) {
        Font font = Minecraft.getInstance().font;
        int mx = getMouseX(), my = getMouseY();

        // Window frame
        g.fill(x + 3, y + 3, x + w + 3, y + h + 3, 0x77000000);
        g.fill(x, y, x + w, y + h, 0xF4141720);
        g.fill(x, y, x + w, y + 20, 0xFA1D2230);
        g.renderOutline(x, y, w, h, 0x66FFFFFF);

        String title = Component.translatable("quest_clusters_editor.replace.title").getString();
        g.drawString(font, font.plainSubstrByWidth(title, w - 28), x + 8, y + 6, 0xFFF0F6FF, false);

        setBox(BTN_CLOSE, x + w - 18, y + 4, 14, 12);
        drawPill(g, font, BTN_CLOSE, "×", false, mx, my, 0x66FF4D4D);

        // Row 1: Mode tabs (left) + Scope pills (right)
        int ty = y + 24;
        int bx = x + 8;
        bx = placePill(g, font, TAB_TEXT, bx, ty,
                Component.translatable("quest_clusters_editor.replace.tab_text").getString(), !itemMode, mx, my, 0xCC2680EB);
        placePill(g, font, TAB_ITEM, bx + 4, ty,
                Component.translatable("quest_clusters_editor.replace.tab_item").getString(), itemMode, mx, my, 0xCC805AD5);

        String bookLbl = Component.translatable("quest_clusters_editor.replace.scope_book").getString();
        int bookW = font.width(bookLbl) + 8;
        setBox(SCOPE_BOOK, x + w - 8 - bookW, ty, bookW, 13);
        drawPill(g, font, SCOPE_BOOK, bookLbl, bookScope, mx, my, 0xAA246B48);

        if (currentChapter != null) {
            String chLbl = Component.translatable("quest_clusters_editor.replace.scope_chapter").getString();
            int chW = font.width(chLbl) + 8;
            setBox(SCOPE_CHAPTER, SCOPE_BOOK[0] - 3 - chW, ty, chW, 13);
            drawPill(g, font, SCOPE_CHAPTER, chLbl, !bookScope, mx, my, 0xAA246B48);
        } else {
            SCOPE_CHAPTER[2] = 0;
        }

        // Row 2 & 3: Input fields
        int r1Y = ty + 17;
        int r2Y = r1Y + 17;
        int lblW = 42;
        String lbl1 = Component.translatable(itemMode
                ? "quest_clusters_editor.replace.old_item" : "quest_clusters_editor.replace.find").getString();
        String lbl2 = Component.translatable(itemMode
                ? "quest_clusters_editor.replace.new_item" : "quest_clusters_editor.replace.replace_with").getString();
        g.drawString(font, lbl1, x + 8, r1Y + 3, 0xFFC2CEDE, false);
        g.drawString(font, lbl2, x + 8, r2Y + 3, 0xFFC2CEDE, false);

        int swapW = 16;
        setBox(BTN_SWAP, x + w - 8 - swapW, r1Y + 8, swapW, 15);
        drawPill(g, font, BTN_SWAP, "⇅", false, mx, my, 0x662680EB);

        if (itemMode) {
            String pickLbl = Component.translatable("quest_clusters_editor.replace.pick_item").getString();
            int pickW = font.width(pickLbl) + 8;
            int pickX = BTN_SWAP[0] - 4 - pickW;
            setBox(BTN_PICK_OLD, pickX, r1Y, pickW, 14);
            setBox(BTN_PICK_NEW, pickX, r2Y, pickW, 14);
            drawPill(g, font, BTN_PICK_OLD, pickLbl, false, mx, my, 0x88805AD5);
            drawPill(g, font, BTN_PICK_NEW, pickLbl, false, mx, my, 0x88805AD5);

            int boxX = x + 8 + lblW + 18;
            int boxW = Math.max(80, pickX - 4 - boxX);
            ItemStack oldStack = resolveItem(BatchReplaceEngine.normalizeItemId(oldItemText));
            ItemStack newStack = resolveItem(BatchReplaceEngine.normalizeItemId(newItemText));
            drawItemSlot(g, x + 8 + lblW, r1Y, oldStack);
            drawItemSlot(g, x + 8 + lblW, r2Y, newStack);

            setBox(BOX_FIRST, boxX, r1Y, boxW, 14);
            setBox(BOX_SECOND, boxX, r2Y, boxW, 14);
            drawInputBox(g, font, BOX_FIRST, oldItemText, "minecraft:iron_ingot", focusedBox == 0,
                    !oldItemText.isBlank() && oldStack.isEmpty());
            drawInputBox(g, font, BOX_SECOND, newItemText, "minecraft:gold_ingot", focusedBox == 1,
                    !newItemText.isBlank() && newStack.isEmpty());
        } else {
            BTN_PICK_OLD[2] = 0;
            BTN_PICK_NEW[2] = 0;
            int boxX = x + 8 + lblW;
            int boxW = Math.max(100, BTN_SWAP[0] - 4 - boxX);
            setBox(BOX_FIRST, boxX, r1Y, boxW, 14);
            setBox(BOX_SECOND, boxX, r2Y, boxW, 14);
            drawInputBox(g, font, BOX_FIRST, findText,
                    Component.translatable("quest_clusters_editor.replace.find_hint").getString(), focusedBox == 0, false);
            drawInputBox(g, font, BOX_SECOND, replaceText,
                    Component.translatable("quest_clusters_editor.replace.replace_hint").getString(), focusedBox == 1, false);
        }

        // Row 4: Option toggles
        int optY = r2Y + 18;
        int ox = x + 8;
        for (int i = 0; i < 5; i++) OPT_BOXES[i][2] = 0;
        if (!itemMode) {
            ox = placeCheck(g, font, OPT_BOXES[0], ox, optY, "opt_title", doTitle, mx, my) + 3;
            ox = placeCheck(g, font, OPT_BOXES[1], ox, optY, "opt_subtitle", doSubtitle, mx, my) + 3;
            ox = placeCheck(g, font, OPT_BOXES[2], ox, optY, "opt_desc", doDesc, mx, my) + 3;
            ox = placeCheck(g, font, OPT_BOXES[3], ox, optY, "opt_clusters", doClusters, mx, my) + 3;
            placeCheck(g, font, OPT_BOXES[4], ox, optY, "opt_case", caseSensitive, mx, my);
        } else {
            ox = placeCheck(g, font, OPT_BOXES[0], ox, optY, "opt_tasks", doTasks, mx, my) + 4;
            ox = placeCheck(g, font, OPT_BOXES[1], ox, optY, "opt_rewards", doRewards, mx, my) + 4;
            ox = placeCheck(g, font, OPT_BOXES[2], ox, optY, "opt_tables", doTables, mx, my) + 4;
            placeCheck(g, font, OPT_BOXES[3], ox, optY, "opt_icons", doIcons, mx, my);
        }

        // Row 5: Live Diff Preview List
        listX = x + 8;
        listY = optY + 17;
        listW = w - 16;
        listH = Math.max(ROW_H * 2, y + h - 25 - listY);
        listRowsCap = Math.max(1, listH / ROW_H);
        int maxScroll = Math.max(0, preview.size() - listRowsCap);
        scrollRow = Mth.clamp(scrollRow, 0, maxScroll);

        g.fill(listX, listY, listX + listW, listY + listH, 0xE60E1017);
        g.renderOutline(listX, listY, listW, listH, 0x38FFFFFF);

        if (preview.isEmpty()) {
            String emptyKey = (itemMode ? oldItemText.isBlank() : findText.isEmpty())
                    ? "quest_clusters_editor.replace.preview_prompt"
                    : "quest_clusters_editor.replace.preview_none";
            g.drawCenteredString(font, Component.translatable(emptyKey),
                    listX + listW / 2, listY + listH / 2 - 4, 0xFF7D889A);
        } else {
            int rowW = listW - (maxScroll > 0 ? 8 : 2);
            int end = Math.min(preview.size(), scrollRow + listRowsCap);
            for (int i = scrollRow; i < end; i++) {
                PreviewHit hit = preview.get(i);
                int ry = listY + 1 + (i - scrollRow) * ROW_H;
                boolean hov = mx >= listX + 1 && mx < listX + 1 + rowW && my >= ry && my < ry + ROW_H - 1;
                if (hov) g.fill(listX + 1, ry, listX + 1 + rowW, ry + ROW_H - 1, 0x22FFFFFF);

                hit.icon().draw(g, listX + 4, ry + 2, 11, 11);
                String tag = "[" + hit.kind() + "] ";
                int tx = listX + 18;
                g.drawString(font, tag, tx, ry + 4, 0xFF60A5FA, false);
                tx += font.width(tag);

                String locShort = font.plainSubstrByWidth(hit.location(), Math.max(36, rowW / 3));
                g.drawString(font, locShort, tx, ry + 4, 0xFFD0DAE8, false);
                tx += font.width(locShort) + 6;

                int remW = Math.max(30, listX + rowW - 4 - tx);
                int half = Math.max(12, (remW - 14) / 2);
                String bStr = font.plainSubstrByWidth(hit.before(), half);
                String aStr = font.plainSubstrByWidth(hit.after(), half);
                g.drawString(font, bStr, tx, ry + 4, 0xFFFCA5A5, false);
                tx += font.width(bStr) + 3;
                g.drawString(font, "→", tx, ry + 4, 0xFF94A3B8, false);
                tx += font.width("→") + 3;
                g.drawString(font, aStr, tx, ry + 4, 0xFF6EE7B7, false);
            }
            if (maxScroll > 0) {
                int sbX = listX + listW - 5;
                int sbH = listH - 2;
                g.fill(sbX, listY + 1, sbX + 3, listY + 1 + sbH, 0x22FFFFFF);
                int th = Math.max(12, sbH * listRowsCap / preview.size());
                int tyThumb = listY + 1 + (sbH - th) * scrollRow / maxScroll;
                g.fill(sbX, tyThumb, sbX + 3, tyThumb + th, 0x99FFFFFF);
            }
        }

        // Bottom bar: match summary + Execute button
        int ay = y + h - 20;
        String execLbl = Component.translatable("quest_clusters_editor.replace.execute").getString();
        int execW = font.width(execLbl) + 14;
        setBox(ACT_EXECUTE, x + w - 8 - execW, ay, execW, 15);
        boolean ok = canExecute();
        drawActionBtn(g, font, ACT_EXECUTE, execLbl, ok, mx, my, 0xCC1F8A5B);

        String summary = Component.translatable("quest_clusters_editor.replace.summary",
                totalMatches, preview.size()).getString();
        g.drawString(font, font.plainSubstrByWidth(summary, Math.max(40, ACT_EXECUTE[0] - 12 - x)),
                x + 8, ay + 4, totalMatches > 0 ? 0xFFFFD86B : 0xFF8A96A8, false);
    }

    private static void drawItemSlot(GuiGraphics g, int x, int y, ItemStack stack) {
        g.fill(x, y, x + 14, y + 14, 0xCC0B0E15);
        g.renderOutline(x, y, 14, 14, 0x44FFFFFF);
        if (!stack.isEmpty()) {
            ItemIcon.getItemIcon(stack).draw(g, x + 1, y + 1, 12, 12);
        }
    }

    private static void drawInputBox(GuiGraphics g, Font font, int[] box, String text, String hint,
                                     boolean focused, boolean invalid) {
        g.fill(box[0], box[1], box[0] + box[2], box[1] + box[3], focused ? 0xFF0A0D14 : 0xCC0D1018);
        int border = invalid ? 0xFFFF5555 : (focused ? 0xFF48E5FF : 0x44FFFFFF);
        g.renderOutline(box[0], box[1], box[2], box[3], border);
        if (text.isEmpty() && !focused) {
            g.drawString(font, font.plainSubstrByWidth(hint, box[2] - 8), box[0] + 4, box[1] + 3, 0xFF647084, false);
        } else {
            String caret = focused && (System.currentTimeMillis() / 500L) % 2L == 0L ? "|" : "";
            int avail = Math.max(16, box[2] - 10);
            String visible = text;
            if (font.width(visible) > avail) {
                while (!visible.isEmpty() && font.width(visible) > avail) {
                    visible = visible.substring(1);
                }
            }
            g.drawString(font, visible + caret, box[0] + 4, box[1] + 3,
                    invalid ? 0xFFFF8888 : 0xFFFFFFFF, false);
        }
    }

    private int placeCheck(GuiGraphics g, Font font, int[] box, int x, int y, String subKey,
                           boolean checked, int mx, int my) {
        String lbl = (checked ? "☑ " : "☐ ")
                + Component.translatable("quest_clusters_editor.replace." + subKey).getString();
        int pw = font.width(lbl) + 8;
        setBox(box, x, y, pw, 13);
        drawPill(g, font, box, lbl, checked, mx, my, 0x772680EB);
        return x + pw;
    }

    @Override
    public boolean mousePressed(MouseButton button) {
        int mx = getMouseX(), my = getMouseY();
        if (button.isLeft()) {
            if (inside(mx, my, BOX_FIRST)) {
                focusedBox = 0;
                return true;
            }
            if (inside(mx, my, BOX_SECOND)) {
                focusedBox = 1;
                return true;
            }
            focusedBox = -1;

            if (inside(mx, my, BTN_CLOSE)) {
                playClickSound();
                questScreen.openGui();
                return true;
            }
            if (inside(mx, my, TAB_TEXT) && itemMode) {
                itemMode = false;
                focusedBox = 0;
                scrollRow = 0;
                rebuildPreview();
                playClickSound();
                return true;
            }
            if (inside(mx, my, TAB_ITEM) && !itemMode) {
                itemMode = true;
                focusedBox = 0;
                scrollRow = 0;
                rebuildPreview();
                playClickSound();
                return true;
            }
            if (inside(mx, my, SCOPE_CHAPTER) && currentChapter != null) {
                bookScope = false;
                scrollRow = 0;
                rebuildPreview();
                playClickSound();
                return true;
            }
            if (inside(mx, my, SCOPE_BOOK)) {
                bookScope = true;
                scrollRow = 0;
                rebuildPreview();
                playClickSound();
                return true;
            }
            if (inside(mx, my, BTN_SWAP)) {
                if (itemMode) {
                    String t = oldItemText;
                    oldItemText = newItemText;
                    newItemText = t;
                } else {
                    String t = findText;
                    findText = replaceText;
                    replaceText = t;
                }
                rebuildPreview();
                playClickSound();
                return true;
            }
            if (itemMode && inside(mx, my, BTN_PICK_OLD)) {
                playClickSound();
                pickItem(false);
                return true;
            }
            if (itemMode && inside(mx, my, BTN_PICK_NEW)) {
                playClickSound();
                pickItem(true);
                return true;
            }

            // Option toggles
            for (int i = 0; i < 5; i++) {
                if (inside(mx, my, OPT_BOXES[i])) {
                    toggleOption(i);
                    scrollRow = 0;
                    rebuildPreview();
                    playClickSound();
                    return true;
                }
            }

            // Click preview row -> jump to object on canvas
            if (mx >= listX && mx < listX + listW - 6 && my >= listY + 1 && my < listY + listH) {
                int idx = scrollRow + (my - (listY + 1)) / ROW_H;
                if (idx >= 0 && idx < preview.size()) {
                    PreviewHit hit = preview.get(idx);
                    ClientQuestFile file = ClientQuestFile.INSTANCE;
                    if (file != null && (hit.questId() != 0L || hit.chapterId() != 0L)) {
                        playClickSound();
                        questScreen.openGui();
                        if (hit.questId() != 0L && file.getQuest(hit.questId()) != null) {
                            questScreen.open(file.getQuest(hit.questId()), false);
                        } else if (file.getChapter(hit.chapterId()) != null) {
                            questScreen.open(file.getChapter(hit.chapterId()), false);
                        }
                        return true;
                    }
                }
            }

            if (canExecute() && inside(mx, my, ACT_EXECUTE)) {
                playClickSound();
                executeReplace();
                questScreen.openGui();
                return true;
            }
        }
        return super.mousePressed(button);
    }

    private void pickItem(boolean isNew) {
        ItemStackConfig cfg = new ItemStackConfig(true, false);
        cfg.setValue(resolveItem(BatchReplaceEngine.normalizeItemId(isNew ? newItemText : oldItemText)));
        new SelectItemStackScreen(cfg, accepted -> {
            this.openGui();
            if (accepted && cfg.getValue() != null && !cfg.getValue().isEmpty()) {
                ResourceLocation rl = BuiltInRegistries.ITEM.getKey(cfg.getValue().getItem());
                if (rl != null) {
                    if (isNew) newItemText = rl.toString();
                    else oldItemText = rl.toString();
                    rebuildPreview();
                }
            }
        }).openGui();
    }

    private void toggleOption(int index) {
        if (!itemMode) {
            switch (index) {
                case 0 -> doTitle = !doTitle;
                case 1 -> doSubtitle = !doSubtitle;
                case 2 -> doDesc = !doDesc;
                case 3 -> doClusters = !doClusters;
                case 4 -> caseSensitive = !caseSensitive;
            }
        } else {
            switch (index) {
                case 0 -> doTasks = !doTasks;
                case 1 -> doRewards = !doRewards;
                case 2 -> doTables = !doTables;
                case 3 -> doIcons = !doIcons;
            }
        }
    }

    @Override
    public boolean keyPressed(Key key) {
        if (focusedBox >= 0) {
            if (key.is(GLFW.GLFW_KEY_ESCAPE)) {
                focusedBox = -1;
                return true;
            }
            if (key.is(GLFW.GLFW_KEY_TAB)) {
                focusedBox = (focusedBox == 0) ? 1 : 0;
                return true;
            }
            if (key.is(GLFW.GLFW_KEY_BACKSPACE)) {
                String cur = activeText();
                if (!cur.isEmpty()) {
                    setActiveText(Screen.hasControlDown() ? "" : cur.substring(0, cur.length() - 1));
                    rebuildPreview();
                }
                return true;
            }
            if (key.is(GLFW.GLFW_KEY_V) && Screen.hasControlDown()) {
                String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
                if (clip != null && !clip.isEmpty()) {
                    String next = activeText() + clip.replace("\r", "").replace("\n", "");
                    setActiveText(next.substring(0, Math.min(96, next.length())));
                    rebuildPreview();
                }
                return true;
            }
            return true;
        }
        return super.keyPressed(key);
    }

    @Override
    public boolean charTyped(char c, KeyModifiers mods) {
        if (focusedBox >= 0 && c >= 32 && c != 127) {
            String cur = activeText();
            if (cur.length() < 96) {
                setActiveText(cur + c);
                rebuildPreview();
            }
            return true;
        }
        return super.charTyped(c, mods);
    }

    private String activeText() {
        if (itemMode) return focusedBox == 0 ? oldItemText : newItemText;
        return focusedBox == 0 ? findText : replaceText;
    }

    private void setActiveText(String v) {
        if (itemMode) {
            if (focusedBox == 0) oldItemText = v;
            else newItemText = v;
        } else {
            if (focusedBox == 0) findText = v;
            else replaceText = v;
        }
    }

    //? if neoforge {
    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (scrollBy(sy)) return true;
        return super.mouseScrolled(mx, my, sx, sy);
    }
    //?} else {
    /*@Override
    public boolean mouseScrolled(double scroll) {
        if (scrollBy(scroll)) return true;
        return super.mouseScrolled(scroll);
    }
    *///?}

    private boolean scrollBy(double scroll) {
        int maxScroll = Math.max(0, preview.size() - listRowsCap);
        if (maxScroll <= 0) return false;
        scrollRow = Mth.clamp(scrollRow + (scroll > 0 ? -2 : 2), 0, maxScroll);
        return true;
    }

    @Override
    public boolean onClosedByKey(Key key) {
        if (focusedBox >= 0 && !key.esc()) return false;
        if (super.onClosedByKey(key)) {
            questScreen.openGui();
            return true;
        }
        return false;
    }

    private static ItemStack resolveItem(String normId) {
        if (normId == null || normId.isEmpty()) return ItemStack.EMPTY;
        ResourceLocation parsed = ResourceLocation.tryParse(normId);
        if (parsed == null) return ItemStack.EMPTY;
        var key = Rl.of(parsed.getNamespace(), parsed.getPath());
        if (!BuiltInRegistries.ITEM.containsKey(key)) return ItemStack.EMPTY;
        return new ItemStack(BuiltInRegistries.ITEM.get(key));
    }

    private static ItemStack rawIconOf(QuestObjectBase obj) {
        return ((QuestObjectIconAccessor) (Object) obj).quest_clusters_editor$rawIcon();
    }

    private static boolean matchesItem(ItemStack stack, String normId) {
        if (stack == null || stack.isEmpty()) return false;
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return key != null && key.toString().equals(normId);
    }

    private static int placePill(GuiGraphics g, Font font, int[] box, int x, int y, String label,
                                 boolean active, int mx, int my, int activeBg) {
        int pw = font.width(label) + 8;
        setBox(box, x, y, pw, 13);
        drawPill(g, font, box, label, active, mx, my, activeBg);
        return x + pw;
    }

    private static void drawPill(GuiGraphics g, Font font, int[] box, String label, boolean active,
                                 int mx, int my, int activeBg) {
        boolean hov = inside(mx, my, box);
        g.fill(box[0], box[1], box[0] + box[2], box[1] + box[3],
                active ? activeBg : (hov ? 0x36FFFFFF : 0x1AFFFFFF));
        g.renderOutline(box[0], box[1], box[2], box[3], active ? 0xAAFFFFFF : 0x38FFFFFF);
        g.drawCenteredString(font, label, box[0] + box[2] / 2, box[1] + 2,
                active || hov ? 0xFFFFFFFF : 0xFFC2CEDE);
    }

    private static void drawActionBtn(GuiGraphics g, Font font, int[] box, String label, boolean enabled,
                                      int mx, int my, int bg) {
        boolean hov = enabled && inside(mx, my, box);
        int fill = !enabled ? 0x22FFFFFF : (hov ? (0xFF000000 | (bg & 0x00FFFFFF)) : bg);
        g.fill(box[0], box[1], box[0] + box[2], box[1] + box[3], fill);
        g.renderOutline(box[0], box[1], box[2], box[3], enabled ? (hov ? 0xFFFFFFFF : 0x77FFFFFF) : 0x28FFFFFF);
        String clipped = font.plainSubstrByWidth(label, Math.max(20, box[2] - 6));
        g.drawCenteredString(font, clipped, box[0] + box[2] / 2, box[1] + 4,
                enabled ? 0xFFFFFFFF : 0xFF778292);
    }

    private static void setBox(int[] box, int x, int y, int w, int h) {
        box[0] = x;
        box[1] = y;
        box[2] = w;
        box[3] = h;
    }

    private static boolean inside(int mx, int my, int[] box) {
        return box[2] > 0 && mx >= box[0] && mx < box[0] + box[2] && my >= box[1] && my < box[1] + box[3];
    }
}
