package com.questclusters.editor.client.gui;

import com.questclusters.client.gui.ClusterWidgets;
import com.questclusters.editor.client.EditorActions;
import com.questclusters.editor.data.ModClassifier;
import com.questclusters.editor.server.ChapterRefactor;
import com.questclusters.mixin.client.QuestScreenAccessor;
import dev.ftb.mods.ftblibrary.icon.Icons;
import dev.ftb.mods.ftblibrary.icon.ItemIcon;
import dev.ftb.mods.ftblibrary.ui.BaseScreen;
import dev.ftb.mods.ftblibrary.ui.ContextMenuItem;
import dev.ftb.mods.ftblibrary.ui.Theme;
import dev.ftb.mods.ftblibrary.ui.input.Key;
import dev.ftb.mods.ftblibrary.ui.input.MouseButton;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.Movable;
import dev.ftb.mods.ftbquests.quest.Quest;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Interactive Mod Namespace Organizer & Chapter Splitter workbench:
 * scans a chapter's quests by Mod ID, lets the author toggle Mods, and executes one-click canvas selection,
 * per-Mod {@code QuestCluster} creation, lossless migration into an existing chapter, or automatic zip-backed
 * batch splitting into dedicated auto-laid-out Mod chapters.
 */
public final class ModArchiverScreen extends BaseScreen {
    private static final int ROW_H = 18;

    /** Last opened instance for deterministic in-game self-testing. */
    public static ModArchiverScreen last;

    private final QuestScreen questScreen;
    private final Chapter chapter;
    private final List<ModClassifier.ModBucket> buckets;
    private final Set<String> checked = new LinkedHashSet<>();

    private boolean autoLayout = true;
    private boolean createLinks = true;
    private int scrollRow;

    private final int[] BTN_ALL = new int[4];
    private final int[] BTN_MODS_ONLY = new int[4];
    private final int[] BTN_NONE = new int[4];
    private final int[] CHK_LAYOUT = new int[4];
    private final int[] CHK_LINKS = new int[4];
    private final int[] BTN_CLOSE = new int[4];

    private final int[] ACT_SELECT = new int[4];
    private final int[] ACT_CLUSTER = new int[4];
    private final int[] ACT_MOVE = new int[4];
    private final int[] ACT_SPLIT = new int[4];

    private int listX, listY, listW, listRowsCap;

    public ModArchiverScreen(QuestScreen questScreen, Chapter chapter) {
        this.questScreen = questScreen;
        this.chapter = chapter;
        this.buckets = ModClassifier.analyzeChapter(chapter);
        for (ModClassifier.ModBucket b : buckets) {
            if (!ModClassifier.MINECRAFT_MOD.equals(b.modId()) && !ModClassifier.MISC_MOD.equals(b.modId())) {
                checked.add(b.modId());
            }
        }
        // If the chapter only has vanilla / misc quests, pre-select the largest bucket for convenience
        if (checked.isEmpty() && !buckets.isEmpty()) {
            checked.add(buckets.get(0).modId());
        }
        last = this;
    }

    public List<ModClassifier.ModBucket> buckets() {
        return buckets;
    }

    @Override
    public boolean onInit() {
        int sw = getScreen().getGuiScaledWidth();
        int sh = getScreen().getGuiScaledHeight();
        setWidth(Math.min(392, Math.max(260, sw - 16)));
        setHeight(Math.min(230, Math.max(164, sh - 24)));
        return true;
    }

    @Override
    public void addWidgets() {
    }

    @Override
    public void drawBackground(GuiGraphics g, Theme theme, int x, int y, int w, int h) {
        Font font = Minecraft.getInstance().font;

        // Window frame
        g.fill(x + 3, y + 3, x + w + 3, y + h + 3, 0x77000000);
        g.fill(x, y, x + w, y + h, 0xF4141720);
        g.fill(x, y, x + w, y + 20, 0xFA1D2230);
        g.renderOutline(x, y, w, h, 0x66FFFFFF);

        int totalQuests = chapter == null ? 0 : chapter.getQuests().size();
        String title = Component.translatable("quest_clusters_editor.archiver.title",
                chapter == null ? "" : chapter.getTitle().getString(), totalQuests, buckets.size()).getString();
        g.drawString(font, font.plainSubstrByWidth(title, w - 28), x + 8, y + 6, 0xFFF0F6FF, false);

        int mx = getMouseX(), my = getMouseY();
        setBox(BTN_CLOSE, x + w - 18, y + 4, 14, 12);
        drawPill(g, font, BTN_CLOSE, "×", false, mx, my, 0x66FF4D4D);

        // Filter & option toolbar row
        int ty = y + 24;
        int bx = x + 8;
        bx = placePill(g, font, BTN_ALL, bx, ty, Component.translatable("quest_clusters_editor.archiver.select_all").getString(), false, mx, my, 0xAA2680EB);
        bx = placePill(g, font, BTN_MODS_ONLY, bx + 4, ty, Component.translatable("quest_clusters_editor.archiver.mods_only").getString(), false, mx, my, 0xAA2680EB);
        bx = placePill(g, font, BTN_NONE, bx + 4, ty, Component.translatable("quest_clusters_editor.archiver.select_none").getString(), false, mx, my, 0xAA2680EB);

        // Right-aligned option toggles: Auto-Layout & Leave QuestLinks
        String linkLbl = (createLinks ? "☑ " : "☐ ") + Component.translatable("quest_clusters_editor.archiver.opt_links").getString();
        int linkW = font.width(linkLbl) + 8;
        setBox(CHK_LINKS, x + w - 8 - linkW, ty, linkW, 13);
        drawPill(g, font, CHK_LINKS, linkLbl, createLinks, mx, my, 0x88246B48);

        String layLbl = (autoLayout ? "☑ " : "☐ ") + Component.translatable("quest_clusters_editor.archiver.opt_layout").getString();
        int layW = font.width(layLbl) + 8;
        if (CHK_LINKS[0] - 4 - layW > bx + 4) {
            setBox(CHK_LAYOUT, CHK_LINKS[0] - 4 - layW, ty, layW, 13);
            drawPill(g, font, CHK_LAYOUT, layLbl, autoLayout, mx, my, 0x882680EB);
        } else {
            CHK_LAYOUT[2] = 0;
        }

        // Mod bucket list area
        listX = x + 8;
        listY = ty + 17;
        listW = w - 16;
        int listH = Math.max(ROW_H * 2, h - 41 - 26);
        listRowsCap = Math.max(1, listH / ROW_H);
        int maxScroll = Math.max(0, buckets.size() - listRowsCap);
        scrollRow = Mth.clamp(scrollRow, 0, maxScroll);

        g.fill(listX, listY, listX + listW, listY + listH, 0xE60E1017);
        g.renderOutline(listX, listY, listW, listH, 0x38FFFFFF);

        if (buckets.isEmpty()) {
            g.drawCenteredString(font, Component.translatable("quest_clusters_editor.archiver.empty"),
                    listX + listW / 2, listY + listH / 2 - 4, 0xFF8A96A8);
        } else {
            int rowW = listW - (maxScroll > 0 ? 8 : 2);
            int end = Math.min(buckets.size(), scrollRow + listRowsCap);
            for (int i = scrollRow; i < end; i++) {
                ModClassifier.ModBucket b = buckets.get(i);
                int ry = listY + 1 + (i - scrollRow) * ROW_H;
                boolean isChk = checked.contains(b.modId());
                boolean hov = mx >= listX + 1 && mx < listX + 1 + rowW && my >= ry && my < ry + ROW_H - 1;
                if (isChk) {
                    g.fill(listX + 1, ry, listX + 1 + rowW, ry + ROW_H - 1, hov ? 0x552680EB : 0x362680EB);
                } else if (hov) {
                    g.fill(listX + 1, ry, listX + 1 + rowW, ry + ROW_H - 1, 0x22FFFFFF);
                }

                // Colour bar + checkbox + item icon + display name + @modid + quest count
                g.fill(listX + 1, ry, listX + 4, ry + ROW_H - 1, b.suggestedColor() | 0xFF000000);
                g.drawString(font, isChk ? "☑" : "☐", listX + 8, ry + 5, isChk ? 0xFF5CE1E6 : 0xFF8A96A8, false);
                ItemIcon.getItemIcon(b.representativeItem()).draw(g, listX + 20, ry + 1, 14, 14);

                String countText = Component.translatable("quest_clusters_editor.archiver.count", b.quests().size()).getString();
                int countW = font.width(countText) + 8;
                String nameText = b.displayName() + "  @" + b.modId();
                g.drawString(font, font.plainSubstrByWidth(nameText, Math.max(40, rowW - 42 - countW)),
                        listX + 38, ry + 5, isChk ? 0xFFFFFFFF : 0xFFD0DAE8, false);
                g.drawString(font, countText, listX + rowW - countW, ry + 5, 0xFFFFD86B, false);
            }
            if (maxScroll > 0) {
                int sbX = listX + listW - 5;
                int sbH = listH - 2;
                g.fill(sbX, listY + 1, sbX + 3, listY + 1 + sbH, 0x22FFFFFF);
                int th = Math.max(12, sbH * listRowsCap / buckets.size());
                int tyThumb = listY + 1 + (sbH - th) * scrollRow / maxScroll;
                g.fill(sbX, tyThumb, sbX + 3, tyThumb + th, 0x99FFFFFF);
            }
        }

        // Bottom 4 action buttons
        int ay = y + h - 21;
        boolean hasAny = !checked.isEmpty();
        int gap = 4;
        int btnW = (w - 16 - gap * 3) / 4;
        setBox(ACT_SELECT, x + 8, ay, btnW, 15);
        setBox(ACT_CLUSTER, x + 8 + (btnW + gap), ay, btnW, 15);
        setBox(ACT_MOVE, x + 8 + (btnW + gap) * 2, ay, btnW, 15);
        setBox(ACT_SPLIT, x + 8 + (btnW + gap) * 3, ay, w - 16 - (btnW + gap) * 3, 15);

        drawActionBtn(g, font, ACT_SELECT, Component.translatable("quest_clusters_editor.archiver.act_select").getString(), hasAny, mx, my, 0xCC2680EB);
        drawActionBtn(g, font, ACT_CLUSTER, Component.translatable("quest_clusters_editor.archiver.act_cluster").getString(), hasAny, mx, my, 0xCC2B7A78);
        drawActionBtn(g, font, ACT_MOVE, Component.translatable("quest_clusters_editor.archiver.act_move").getString(), hasAny, mx, my, 0xCC6B46C1);
        drawActionBtn(g, font, ACT_SPLIT, Component.translatable("quest_clusters_editor.archiver.act_split").getString(), hasAny, mx, my, 0xCCC05621);
    }

    @Override
    public boolean mousePressed(MouseButton button) {
        int mx = getMouseX(), my = getMouseY();
        if (button.isLeft()) {
            if (inside(mx, my, BTN_CLOSE)) {
                playClickSound();
                questScreen.openGui();
                return true;
            }
            if (inside(mx, my, BTN_ALL)) {
                buckets.forEach(b -> checked.add(b.modId()));
                playClickSound();
                return true;
            }
            if (inside(mx, my, BTN_MODS_ONLY)) {
                checked.clear();
                for (var b : buckets) {
                    if (!ModClassifier.MINECRAFT_MOD.equals(b.modId()) && !ModClassifier.MISC_MOD.equals(b.modId())) {
                        checked.add(b.modId());
                    }
                }
                playClickSound();
                return true;
            }
            if (inside(mx, my, BTN_NONE)) {
                checked.clear();
                playClickSound();
                return true;
            }
            if (inside(mx, my, CHK_LAYOUT)) {
                autoLayout = !autoLayout;
                playClickSound();
                return true;
            }
            if (inside(mx, my, CHK_LINKS)) {
                createLinks = !createLinks;
                playClickSound();
                return true;
            }

            // Bucket row toggle
            if (mx >= listX && mx < listX + listW && my >= listY && my < listY + listRowsCap * ROW_H) {
                int idx = scrollRow + (my - listY) / ROW_H;
                if (idx >= 0 && idx < buckets.size()) {
                    String modId = buckets.get(idx).modId();
                    if (!checked.remove(modId)) checked.add(modId);
                    playClickSound();
                    return true;
                }
            }

            if (!checked.isEmpty()) {
                if (inside(mx, my, ACT_SELECT)) {
                    playClickSound();
                    selectOnCanvas();
                    return true;
                }
                if (inside(mx, my, ACT_CLUSTER)) {
                    playClickSound();
                    sendArchive("cluster", 0L);
                    questScreen.openGui();
                    return true;
                }
                if (inside(mx, my, ACT_MOVE)) {
                    playClickSound();
                    openTargetChapterMenu();
                    return true;
                }
                if (inside(mx, my, ACT_SPLIT)) {
                    playClickSound();
                    sendArchive("split", 0L);
                    questScreen.openGui();
                    return true;
                }
            }
        }
        return super.mousePressed(button);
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
        int maxScroll = Math.max(0, buckets.size() - listRowsCap);
        if (maxScroll <= 0) return false;
        scrollRow = Mth.clamp(scrollRow + (scroll > 0 ? -2 : 2), 0, maxScroll);
        return true;
    }

    @Override
    public boolean onClosedByKey(Key key) {
        if (super.onClosedByKey(key)) {
            questScreen.openGui();
            return true;
        }
        return false;
    }

    public void selectOnCanvas() {
        questScreen.openGui();
        if (chapter != null) questScreen.open(chapter, false);
        List<Movable> sel = ((QuestScreenAccessor) questScreen).quest_clusters$getSelectedObjects();
        sel.clear();
        for (var b : buckets) {
            if (!checked.contains(b.modId())) continue;
            for (Quest q : b.quests()) {
                ClusterWidgets.reveal(q);
                if (!sel.contains(q)) sel.add(q);
            }
        }
    }

    public void sendArchive(String mode, long targetChapterId) {
        if (chapter == null || checked.isEmpty()) return;
        CompoundTag req = new CompoundTag();
        req.putLong("source_chapter", chapter.id);
        req.putString("mode", mode);
        req.putLong("target_chapter", targetChapterId);
        req.putBoolean("auto_layout", autoLayout);
        req.putBoolean("create_links", createLinks);
        ListTag mods = new ListTag();
        for (String m : checked) mods.add(StringTag.valueOf(m));
        req.put("mods", mods);
        EditorActions.send(ChapterRefactor.ACTION_MOD_ARCHIVE, req);
    }

    private void openTargetChapterMenu() {
        ClientQuestFile file = ClientQuestFile.INSTANCE;
        if (file == null) return;
        List<ContextMenuItem> items = new ArrayList<>();
        file.forAllChapters(ch -> {
            if (ch != chapter) {
                items.add(new ContextMenuItem(ch.getTitle(), ch.getIcon(), b -> {
                    sendArchive("move", ch.id);
                    questScreen.openGui();
                    questScreen.open(ch, false);
                }));
            }
        });
        if (items.isEmpty()) {
            items.add(new ContextMenuItem(Component.translatable("quest_clusters_editor.archiver.no_other_chapters"),
                    Icons.INFO, b -> {}).setEnabled(false));
        }
        openContextMenu(items);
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
