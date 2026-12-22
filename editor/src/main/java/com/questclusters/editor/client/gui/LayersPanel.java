package com.questclusters.editor.client.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.questclusters.client.ClientClusters;
import com.questclusters.client.ClusterViewState;
import com.questclusters.client.gui.ClusterEditor;
import com.questclusters.client.gui.ClusterIcon;
import com.questclusters.client.gui.ScreenKeys;
import com.questclusters.data.QuestCluster;
import com.questclusters.editor.client.ClientEditor;
import com.questclusters.editor.client.EditorActions;
import com.questclusters.editor.data.CanvasElement;
import com.questclusters.editor.data.NodeKeys;
import com.questclusters.mixin.client.QuestScreenAccessor;
import com.questclusters.platform.Ftbq;
import dev.ftb.mods.ftblibrary.icon.Icon;
import dev.ftb.mods.ftblibrary.ui.input.Key;
import dev.ftb.mods.ftblibrary.ui.input.KeyModifiers;
import dev.ftb.mods.ftblibrary.ui.input.MouseButton;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.ChapterImage;
import dev.ftb.mods.ftbquests.quest.Movable;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.QuestLink;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Adobe Photoshop / Illustrator-style docked Layers & Outliner panel ({@code F7}): browse, filter, multi-select,
 * pan to, expand/collapse clusters, lock/unlock background images from drag-box selection, and temporarily hide
 * canvas media layers with one click.
 */
public final class LayersPanel {
    public static final int PANEL_W = 166;
    private static final int ROW_H = 15;
    private static final int PANEL_BG = 0xEC15171E;
    private static final int HEADER_BG = 0xF41D202A;
    private static final int SECTION_BG = 0xE0212532;
    private static final int ROW_SEL = 0x992680EB;
    private static final int ROW_HOVER = 0x33FFFFFF;
    private static final int BORDER = 0x55FFFFFF;

    private static boolean open;
    private static boolean searchFocused;
    private static String filter = "";
    private static int scrollRow;
    private static boolean clustersOpen = true, questsOpen = true, mediaOpen = true;
    private static boolean hideMedia;
    private static long lastClickedId;
    private static long lastClickMs;

    private static int px, py, pw, ph;
    private static final int[] CLOSE_BOX = new int[4];
    private static final int[] SEARCH_BOX = new int[4];
    private static final int[] CLEAR_SEARCH_BOX = new int[4];
    private static final int[] SELECT_ALL_BOX = new int[4];

    private sealed interface Row {
        record Section(int group, String titleKey, int count, boolean expanded, boolean hasEye, boolean eyeOn) implements Row {
        }

        record ClusterRow(QuestCluster cluster, boolean expanded) implements Row {
        }

        record QuestRow(Movable movable, Icon icon, String title, boolean isLink) implements Row {
        }

        record MediaRow(ChapterImage image, long id, String tag, int tagColor, String label, boolean locked) implements Row {
        }
    }

    private static final List<Row> VISIBLE_ROWS = new ArrayList<>();
    private static int listTop, listRowsCapacity;

    private LayersPanel() {
    }

    public static void clear() {
        open = false;
        searchFocused = false;
        filter = "";
        scrollRow = 0;
        hideMedia = false;
        VISIBLE_ROWS.clear();
        pw = 0;
    }

    public static boolean isOpen() {
        return open;
    }

    public static void setOpen(boolean on) {
        open = on;
        if (!on) {
            searchFocused = false;
        } else {
            FloatingPanel.LAYERS.opened();
            QuestChainHud.setSidebarOpen(false);
        }
    }

    public static void toggle() {
        setOpen(!open);
    }

    public static boolean isSearchFocused() {
        return open && searchFocused;
    }

    public static void setFilter(String text) {
        filter = text == null ? "" : text;
        scrollRow = 0;
    }

    /** Selects every quest/link currently matching the active filter on {@code qs}. */
    public static int selectFilteredQuests(QuestScreen qs) {
        Chapter ch = ((QuestScreenAccessor) qs).quest_clusters$getSelectedChapter();
        rebuildRows(ch);
        var sel = ((QuestScreenAccessor) qs).quest_clusters$getSelectedObjects();
        sel.clear();
        int count = 0;
        for (Row r : VISIBLE_ROWS) {
            if (r instanceof Row.QuestRow qr) {
                if (qr.movable() instanceof Quest q) com.questclusters.client.gui.ClusterWidgets.reveal(q);
                if (!sel.contains(qr.movable())) {
                    sel.add(qr.movable());
                    count++;
                }
            }
        }
        return count;
    }

    /** True while the author has clicked the media section's eye icon in edit mode to hide images on canvas. */
    public static boolean isMediaHiddenOnCanvas() {
        return hideMedia && ClientQuestFile.INSTANCE != null && ClientQuestFile.INSTANCE.canEdit();
    }

    public static void setMediaHiddenOnCanvas(boolean hide) {
        hideMedia = hide;
    }

    public static int visibleRowCount() {
        return VISIBLE_ROWS.size();
    }

    /** Width reserved on the right side of {@link QuestScreen} when the Layers panel is docked open. */
    public static int dockedWidth(QuestScreen qs) {
        if (!isVisible(qs)) return 0;
        return PANEL_W + 4;
    }

    public static boolean isVisible(QuestScreen qs) {
        return open && ClientQuestFile.INSTANCE != null && ClientQuestFile.INSTANCE.canEdit()
                && !qs.isViewingQuest() && !qs.anyModalPanelOpen()
                && ((QuestScreenAccessor) qs).quest_clusters$getSelectedChapter() != null;
    }

    public static boolean isMouseInside(QuestScreen qs, int mx, int my) {
        return isVisible(qs) && pw > 0 && mx >= px && mx < px + pw && my >= py && my < py + ph;
    }

    public static void renderForeground(GuiGraphics g, QuestScreen qs, int mouseX, int mouseY) {
        pw = 0;
        CLOSE_BOX[2] = SEARCH_BOX[2] = CLEAR_SEARCH_BOX[2] = SELECT_ALL_BOX[2] = 0;
        if (!isVisible(qs)) {
            searchFocused = false;
            return;
        }
        Chapter chapter = ((QuestScreenAccessor) qs).quest_clusters$getSelectedChapter();
        rebuildRows(chapter);

        pw = PANEL_W;
        px = qs.width - pw - 22;
        py = 6;
        int navH = NavigatorHud.reservedBottomHeight(qs);
        ph = Math.max(100, qs.height - py - navH - 8);

        Font font = Minecraft.getInstance().font;
        g.pose().pushPose();
        g.pose().translate(0F, 0F, 410F);

        // Panel frame + shadow
        g.fill(px + 2, py + 2, px + pw + 2, py + ph + 2, 0x66000000);
        g.fill(px, py, px + pw, py + ph, PANEL_BG);
        g.fill(px, py, px + pw, py + 18, HEADER_BG);
        g.renderOutline(px, py, pw, ph, BORDER);
        g.fill(px + 1, py + 18, px + pw - 1, py + 19, 0x33FFFFFF);

        // Header title + close button
        Component header = Component.translatable("quest_clusters_editor.layers.title");
        g.drawString(font, header, px + 6, py + 5, 0xFFE8F0FA, false);

        int cx = px + pw - 15, cy = py + 3;
        CLOSE_BOX[0] = cx;
        CLOSE_BOX[1] = cy;
        CLOSE_BOX[2] = 12;
        CLOSE_BOX[3] = 12;
        boolean hoverClose = mouseX >= cx && mouseX < cx + 12 && mouseY >= cy && mouseY < cy + 12;
        if (hoverClose) g.fill(cx, cy, cx + 12, cy + 12, 0x55FF4D4D);
        g.drawCenteredString(font, "×", cx + 6, cy + 2, hoverClose ? 0xFFFFFFFF : 0xFF9AA4B2);

        // Search input box (+ [☑] Select All Filtered button when filter is non-empty)
        boolean hasFilter = !filter.isEmpty();
        int selBtnW = hasFilter ? 14 : 0;
        int sx = px + 5, sy = py + 22, sw = pw - 10 - (hasFilter ? selBtnW + 3 : 0), sh = 14;
        SEARCH_BOX[0] = sx;
        SEARCH_BOX[1] = sy;
        SEARCH_BOX[2] = sw;
        SEARCH_BOX[3] = sh;
        g.fill(sx, sy, sx + sw, sy + sh, 0xCC0D0F14);
        g.renderOutline(sx, sy, sw, sh, searchFocused ? 0xFF2680EB : 0x44FFFFFF);
        if (filter.isEmpty() && !searchFocused) {
            String hint = font.plainSubstrByWidth(
                    Component.translatable("quest_clusters_editor.layers.search").getString(), sw - 8);
            g.drawString(font, hint, sx + 4, sy + 3, 0xFF707A8A, false);
        } else {
            String disp = font.plainSubstrByWidth(filter, sw - 18);
            if (searchFocused && (System.currentTimeMillis() / 500L) % 2L == 0L) disp = disp + "|";
            g.drawString(font, disp, sx + 4, sy + 3, filter.strip().startsWith("@") ? 0xFF5CE1E6 : 0xFFFFFFFF, false);
            if (hasFilter) {
                int clx = sx + sw - 12, cly = sy + 1;
                CLEAR_SEARCH_BOX[0] = clx;
                CLEAR_SEARCH_BOX[1] = cly;
                CLEAR_SEARCH_BOX[2] = 11;
                CLEAR_SEARCH_BOX[3] = 12;
                boolean hc = mouseX >= clx && mouseX < clx + 11 && mouseY >= cly && mouseY < cly + 12;
                g.drawCenteredString(font, "×", clx + 5, cly + 2, hc ? 0xFFFFFFFF : 0xFF8892A0);
            }
        }
        if (hasFilter) {
            int bx = sx + sw + 3;
            SELECT_ALL_BOX[0] = bx;
            SELECT_ALL_BOX[1] = sy;
            SELECT_ALL_BOX[2] = selBtnW;
            SELECT_ALL_BOX[3] = sh;
            boolean hb = mouseX >= bx && mouseX < bx + selBtnW && mouseY >= sy && mouseY < sy + sh;
            g.fill(bx, sy, bx + selBtnW, sy + sh, hb ? 0xDD2680EB : 0x662680EB);
            g.renderOutline(bx, sy, selBtnW, sh, 0x88FFFFFF);
            g.drawCenteredString(font, "☑", bx + selBtnW / 2, sy + 3, 0xFFFFFFFF);
        }

        // Rows list
        listTop = sy + sh + 4;
        int listH = Math.max(ROW_H, py + ph - 4 - listTop);
        listRowsCapacity = Math.max(1, listH / ROW_H);
        int maxScroll = Math.max(0, VISIBLE_ROWS.size() - listRowsCapacity);
        scrollRow = Mth.clamp(scrollRow, 0, maxScroll);

        var selected = ((QuestScreenAccessor) qs).quest_clusters$getSelectedObjects();
        int endRow = Math.min(VISIBLE_ROWS.size(), scrollRow + listRowsCapacity);
        for (int idx = scrollRow; idx < endRow; idx++) {
            int ry = listTop + (idx - scrollRow) * ROW_H;
            int rw = pw - (maxScroll > 0 ? 7 : 2);
            int rx = px + 1;
            boolean rowHover = mouseX >= rx && mouseX < rx + rw && mouseY >= ry && mouseY < ry + ROW_H;
            drawRow(g, font, VISIBLE_ROWS.get(idx), rx, ry, rw, rowHover, mouseX, selected);
        }

        // Scrollbar
        if (maxScroll > 0) {
            int trackX = px + pw - 5;
            int trackH = listRowsCapacity * ROW_H;
            g.fill(trackX, listTop, trackX + 3, listTop + trackH, 0x22FFFFFF);
            int thumbH = Math.max(12, trackH * listRowsCapacity / Math.max(1, VISIBLE_ROWS.size()));
            int thumbY = listTop + (trackH - thumbH) * scrollRow / maxScroll;
            g.fill(trackX, thumbY, trackX + 3, thumbY + thumbH, 0x889AA4B2);
        }

        g.pose().popPose();
    }

    private static void drawRow(GuiGraphics g, Font font, Row row, int rx, int ry, int rw, boolean hover, int mouseX,
                                List<Movable> selected) {
        if (row instanceof Row.Section sec) {
            g.fill(rx, ry, rx + rw, ry + ROW_H - 1, SECTION_BG);
            String arrow = sec.expanded() ? "▾ " : "▸ ";
            String title = arrow + Component.translatable(sec.titleKey()).getString() + " (" + sec.count() + ")";
            g.drawString(font, font.plainSubstrByWidth(title, rw - (sec.hasEye() ? 22 : 8)), rx + 4, ry + 3, 0xFFD0DAE8, false);
            if (sec.hasEye()) {
                int ex = rx + rw - 16;
                boolean eyeHover = hover && mouseX >= ex;
                if (eyeHover) g.fill(ex, ry + 1, ex + 14, ry + ROW_H - 2, 0x33FFFFFF);
                g.drawCenteredString(font, sec.eyeOn() ? "◉" : "○", ex + 7, ry + 3,
                        sec.eyeOn() ? 0xFF48E5FF : 0xFF68707E);
            }
            return;
        }

        if (row instanceof Row.ClusterRow cr) {
            QuestCluster c = cr.cluster();
            if (hover) g.fill(rx, ry, rx + rw, ry + ROW_H, ROW_HOVER);
            // Expand toggle gutter [0..14]
            g.drawString(font, cr.expanded() ? "▾" : "▸", rx + 5, ry + 3, 0xFFAAB4C4, false);
            // Colour dot / icon
            Icon ic = ClusterIcon.asFtbIcon(c);
            if (!ic.isEmpty()) {
                drawIconSafe(g, ic, rx + 14, ry + 2, 11);
            } else {
                g.fill(rx + 15, ry + 4, rx + 23, ry + 12, c.color() | 0xFF000000);
                g.renderOutline(rx + 15, ry + 4, 8, 8, 0x88FFFFFF);
            }
            String countBadge = String.valueOf(c.members().size());
            int badgeW = font.width(countBadge) + 4;
            String name = font.plainSubstrByWidth(c.title(), Math.max(20, rw - 30 - badgeW));
            g.drawString(font, name, rx + 27, ry + 3, 0xFFF0F4FA, false);
            g.drawString(font, countBadge, rx + rw - badgeW - 2, ry + 3, 0xFF7D8796, false);
            return;
        }

        if (row instanceof Row.QuestRow qr) {
            boolean isSel = selected.contains(qr.movable());
            if (isSel) g.fill(rx, ry, rx + rw, ry + ROW_H, ROW_SEL);
            else if (hover) g.fill(rx, ry, rx + rw, ry + ROW_H, ROW_HOVER);
            if (!qr.icon().isEmpty()) {
                drawIconSafe(g, qr.icon(), rx + 6, ry + 2, 11);
            }
            String prefix = qr.isLink() ? "🔗 " : "";
            String label = font.plainSubstrByWidth(prefix + qr.title(), Math.max(20, rw - 24));
            g.drawString(font, label, rx + 20, ry + 3, isSel ? 0xFFFFFFFF : 0xFFDCE4F0, false);
            return;
        }

        if (row instanceof Row.MediaRow mr) {
            boolean isSel = selected.contains(mr.image());
            if (isSel) g.fill(rx, ry, rx + rw, ry + ROW_H, ROW_SEL);
            else if (hover) g.fill(rx, ry, rx + rw, ry + ROW_H, ROW_HOVER);

            // Type badge pill
            int tw = font.width(mr.tag()) + 4;
            g.fill(rx + 5, ry + 2, rx + 5 + tw, ry + ROW_H - 2, 0x66000000 | (mr.tagColor() & 0xFFFFFF));
            g.drawString(font, mr.tag(), rx + 7, ry + 3, 0xFF000000 | mr.tagColor(), false);

            int textX = rx + 8 + tw;
            String label = font.plainSubstrByWidth(mr.label(), Math.max(16, rw - (textX - rx) - 18));
            g.drawString(font, label, textX, ry + 3, isSel ? 0xFFFFFFFF : (hideMedia ? 0xFF707886 : 0xFFD2DAE6), false);

            // Lock button on the right (toggles box-select exclusion)
            int lx = rx + rw - 15;
            boolean lockHover = hover && mouseX >= lx;
            if (lockHover) g.fill(lx, ry + 1, lx + 13, ry + ROW_H - 1, 0x33FFFFFF);
            String lockGlyph = mr.locked() ? "L" : "·";
            int lockCol = mr.locked() ? 0xFFFFB84D : (hover ? 0xFF9AA4B2 : 0x55707A88);
            if (mr.locked()) {
                g.renderOutline(lx + 2, ry + 2, 9, 11, 0x99FFB84D);
            }
            g.drawCenteredString(font, lockGlyph, lx + 6, ry + 3, lockCol);
        }
    }

    public static boolean mousePressed(QuestScreen qs, MouseButton button) {
        if (!isVisible(qs) || pw <= 0) return false;
        int mx = qs.getMouseX(), my = qs.getMouseY();
        if (mx < px || mx >= px + pw || my < py || my >= py + ph) {
            searchFocused = false;
            return false;
        }
        if (button.isLeft() && inside(mx, my, CLOSE_BOX)) {
            setOpen(false);
            playClick();
            return true;
        }
        if (button.isLeft() && inside(mx, my, CLEAR_SEARCH_BOX)) {
            filter = "";
            scrollRow = 0;
            playClick();
            return true;
        }
        if (button.isLeft() && inside(mx, my, SELECT_ALL_BOX)) {
            selectFilteredQuests(qs);
            playClick();
            return true;
        }
        if (inside(mx, my, SEARCH_BOX)) {
            searchFocused = true;
            if (button.isRight()) {
                filter = "";
                scrollRow = 0;
            }
            return true;
        }
        searchFocused = false;

        if (my >= listTop) {
            int idx = scrollRow + (my - listTop) / ROW_H;
            if (idx >= 0 && idx < VISIBLE_ROWS.size()) {
                handleRowClick(qs, VISIBLE_ROWS.get(idx), button, mx);
                return true;
            }
        }
        return true;
    }

    private static void handleRowClick(QuestScreen qs, Row row, MouseButton button, int mx) {
        int rw = pw - 4;
        int rx = px + 1;
        playClick();
        if (row instanceof Row.Section sec) {
            if (sec.hasEye() && mx >= rx + rw - 16) {
                hideMedia = !hideMedia;
                return;
            }
            switch (sec.group()) {
                case 0 -> clustersOpen = !clustersOpen;
                case 1 -> questsOpen = !questsOpen;
                case 2 -> mediaOpen = !mediaOpen;
            }
            return;
        }

        var selected = ((QuestScreenAccessor) qs).quest_clusters$getSelectedObjects();
        boolean multi = Screen.hasControlDown() || Screen.hasShiftDown();

        if (row instanceof Row.ClusterRow cr) {
            QuestCluster c = cr.cluster();
            if (button.isRight()) {
                qs.openContextMenu(ClusterEditor.clusterMenu(qs, c));
                return;
            }
            if (mx < rx + 15) {
                ClusterViewState.toggle(c);
                return;
            }
            ClusterViewState.setExpanded(c, true);
            if (!multi) selected.clear();
            for (long mid : c.members()) {
                if (Ftbq.lookup(ClientQuestFile.INSTANCE, mid) instanceof Movable m && !selected.contains(m)) {
                    qs.toggleSelected(m);
                }
            }
            qs.questPanel.scrollTo(c.x(), c.y());
            return;
        }

        if (row instanceof Row.QuestRow qr) {
            Movable m = qr.movable();
            long now = System.currentTimeMillis();
            if (button.isLeft() && lastClickedId == m.getMovableID() && now - lastClickMs < 350L && m instanceof Quest q) {
                qs.open(q, false);
                lastClickedId = 0L;
                return;
            }
            lastClickedId = m.getMovableID();
            lastClickMs = now;
            if (m instanceof Quest q) {
                ClientClusters.store().clusterOfMember(q.id).ifPresent(c -> ClusterViewState.setExpanded(c, true));
            } else if (m instanceof QuestLink l) {
                ClientClusters.store().clusterOfMember(l.id).ifPresent(c -> ClusterViewState.setExpanded(c, true));
            }
            qs.questPanel.refreshWidgets();
            selectAndPan(qs, selected, m, multi);
            return;
        }

        if (row instanceof Row.MediaRow mr) {
            if (mx >= rx + rw - 15) {
                EditorActions.setExcluded(List.of(mr.id()), !mr.locked());
                return;
            }
            selectAndPan(qs, selected, mr.image(), multi);
        }
    }

    private static void selectAndPan(QuestScreen qs, List<Movable> selected, Movable target, boolean multi) {
        if (multi) {
            qs.toggleSelected(target);
        } else {
            selected.clear();
            selected.add(target);
        }
        qs.questPanel.scrollTo(target.getX(), target.getY());
    }

    public static boolean mouseScrolled(QuestScreen qs, double dy) {
        if (!isMouseInside(qs, qs.getMouseX(), qs.getMouseY())) return false;
        int step = dy > 0 ? -2 : 2;
        int maxScroll = Math.max(0, VISIBLE_ROWS.size() - Math.max(1, listRowsCapacity));
        scrollRow = Mth.clamp(scrollRow + step, 0, maxScroll);
        return true;
    }

    public static boolean keyPressed(QuestScreen qs, Key key) {
        if (ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit() || !ScreenKeys.onCanvas(qs)) {
            return false;
        }
        if (key.is(GLFW.GLFW_KEY_F7)) {
            toggle();
            playClick();
            return true;
        }
        if (!isVisible(qs) || !searchFocused) return false;
        if (key.is(GLFW.GLFW_KEY_ENTER) || key.is(GLFW.GLFW_KEY_KP_ENTER)) {
            searchFocused = false;
            if (!filter.isBlank()) {
                selectFilteredQuests(qs);
                playClick();
            }
            return true;
        }
        if (key.is(GLFW.GLFW_KEY_ESCAPE)) {
            searchFocused = false;
            return true;
        }
        if (key.is(GLFW.GLFW_KEY_BACKSPACE)) {
            if (!filter.isEmpty()) {
                filter = Screen.hasControlDown() ? "" : filter.substring(0, filter.length() - 1);
                scrollRow = 0;
            }
            return true;
        }
        if (key.is(GLFW.GLFW_KEY_V) && Screen.hasControlDown()) {
            String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
            if (clip != null && !clip.isBlank() && clip.length() <= 64) {
                filter = (filter + clip.strip()).substring(0, Math.min(48, filter.length() + clip.strip().length()));
                scrollRow = 0;
            }
            return true;
        }
        // Swallow other letter keys while typing in the filter box so they don't trigger canvas hotkeys (e.g. 'I')
        return true;
    }

    public static boolean charTyped(QuestScreen qs, char c, KeyModifiers mods) {
        if (!isVisible(qs) || !searchFocused) return false;
        if (c >= 32 && c != 127 && filter.length() < 48) {
            filter += c;
            scrollRow = 0;
            return true;
        }
        return false;
    }

    private static void rebuildRows(Chapter chapter) {
        VISIBLE_ROWS.clear();
        if (chapter == null) return;
        String q = filter.strip().toLowerCase(Locale.ROOT);
        boolean modMode = q.startsWith("@");
        String modQuery = modMode ? q.substring(1).strip() : "";

        // 1. Clusters
        List<Row.ClusterRow> clusterRows = new ArrayList<>();
        for (QuestCluster c : ClientClusters.store().byChapter(chapter.id)) {
            if (!modMode && (q.isEmpty() || c.title().toLowerCase(Locale.ROOT).contains(q))) {
                clusterRows.add(new Row.ClusterRow(c, ClusterViewState.isExpanded(c)));
            }
        }
        VISIBLE_ROWS.add(new Row.Section(0, "quest_clusters_editor.layers.clusters", clusterRows.size(),
                clustersOpen, false, true));
        if (clustersOpen) VISIBLE_ROWS.addAll(clusterRows);

        // 2. Quests & Links
        List<Row.QuestRow> questRows = new ArrayList<>();
        List<Quest> sortedQuests = new ArrayList<>(chapter.getQuests());
        sortedQuests.sort(Comparator.comparingDouble(Quest::getY).thenComparingDouble(Quest::getX));
        for (Quest quest : sortedQuests) {
            String title = quest.getTitle().getString();
            if (title.isBlank()) title = NodeKeys.hex(quest.id);
            boolean match = modMode
                    ? com.questclusters.editor.data.ModClassifier.matchesModQuery(quest, modQuery)
                    : (q.isEmpty() || title.toLowerCase(Locale.ROOT).contains(q)
                    || NodeKeys.hex(quest.id).toLowerCase(Locale.ROOT).contains(q));
            if (match) {
                questRows.add(new Row.QuestRow(quest, quest.getIcon(), title, false));
            }
        }
        for (QuestLink link : chapter.getQuestLinks()) {
            String title = link.getTitle().getString();
            if (title.isBlank()) title = NodeKeys.hex(link.id);
            boolean match = modMode
                    ? link.getQuest().map(tq -> com.questclusters.editor.data.ModClassifier.matchesModQuery(tq, modQuery)).orElse(false)
                    : (q.isEmpty() || title.toLowerCase(Locale.ROOT).contains(q));
            if (match) {
                questRows.add(new Row.QuestRow(link, link.getIcon(), title, true));
            }
        }
        VISIBLE_ROWS.add(new Row.Section(1, "quest_clusters_editor.layers.quests", questRows.size(),
                questsOpen, false, true));
        if (questsOpen) VISIBLE_ROWS.addAll(questRows);

        // 3. Media & Images
        List<Row.MediaRow> mediaRows = new ArrayList<>();
        var excluded = ClientEditor.book().excludedImages;
        for (ChapterImage img : chapter.getImages()) {
            long id = Ftbq.id(img);
            boolean locked = excluded.contains(id);
            CanvasElement el = CanvasElement.parse(Ftbq.clickData(img));
            String tag;
            int tagCol;
            String label;
            if (el instanceof CanvasElement.Text tx) {
                tag = "T";
                tagCol = 0x7CE8FF;
                label = tx.text();
            } else if (el instanceof CanvasElement.Gif gf) {
                tag = "GIF";
                tagCol = 0xFF8AE2;
                label = shortPath(gf.resource());
            } else if (el instanceof CanvasElement.Video vd) {
                tag = "VID";
                tagCol = 0xFFA64D;
                label = shortPath(vd.path());
            } else if (el instanceof CanvasElement.Anchor) {
                tag = "•";
                tagCol = 0xB8C4D4;
                label = Component.translatable("quest_clusters_editor.layers.anchor").getString()
                        + String.format(Locale.ROOT, " (%.1f, %.1f)", img.getX(), img.getY());
            } else {
                tag = "IMG";
                tagCol = 0x8AFFA8;
                label = shortPath(img.getImage().toString());
            }
            if (!modMode && (q.isEmpty() || label.toLowerCase(Locale.ROOT).contains(q) || tag.toLowerCase(Locale.ROOT).contains(q))) {
                mediaRows.add(new Row.MediaRow(img, id, tag, tagCol, label, locked));
            }
        }
        VISIBLE_ROWS.add(new Row.Section(2, "quest_clusters_editor.layers.media", mediaRows.size(),
                mediaOpen, true, !hideMedia));
        if (mediaOpen) VISIBLE_ROWS.addAll(mediaRows);
    }

    private static String shortPath(String s) {
        if (s == null || s.isEmpty()) return "(empty)";
        int slash = s.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < s.length()) return s.substring(slash + 1);
        int colon = s.indexOf(':');
        if (colon >= 0 && colon + 1 < s.length()) return s.substring(colon + 1);
        return s;
    }

    private static boolean inside(int mx, int my, int[] box) {
        return box[2] > 0 && mx >= box[0] && mx < box[0] + box[2] && my >= box[1] && my < box[1] + box[3];
    }

    private static void drawIconSafe(GuiGraphics g, Icon icon, int x, int y, int size) {
        try {
            icon.draw(g, x, y, size, size);
        } catch (RuntimeException ignored) {
        }
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
    }

    private static void playClick() {
        var mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.15F));
        }
    }
}
