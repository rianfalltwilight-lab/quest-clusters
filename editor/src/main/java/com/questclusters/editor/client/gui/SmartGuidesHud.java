package com.questclusters.editor.client.gui;

import com.questclusters.client.ClientClusters;
import com.questclusters.client.ClusterViewState;
import com.questclusters.data.QuestCluster;
import com.questclusters.editor.EditorConfig;
import com.questclusters.editor.client.EditorActions;
import com.questclusters.editor.data.CanvasAlign;
import com.questclusters.mixin.client.QuestPanelAccessor;
import com.questclusters.mixin.client.QuestScreenAccessor;
import com.questclusters.platform.Ftbq;
import dev.ftb.mods.ftblibrary.ui.input.MouseButton;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestPanel;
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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Adobe Illustrator / Figma-style Smart Guides (magenta alignment lines + cyan equal-spacing indicators + magnetic
 * snap during object move) and the top-centre floating Align & Distribute control bar when 2+ objects are selected.
 */
public final class SmartGuidesHud {
    private static final int MAGENTA = 0xFFFF2EC4;
    private static final int CYAN = 0xFF00E5FF;
    private static final int BAR_BG = 0xE616181F;
    private static final int BAR_BORDER = 0x55FFFFFF;
    private static final int ACCENT_BLUE = 0xFF2680EB;

    private static CanvasAlign.SnapResult activeGuides = CanvasAlign.SnapResult.EMPTY;
    private static long flashUntilMs;
    private static int barX, barY, barW, barH;
    private static final int BTN_COUNT = 11;
    private static final int[][] BTN_RECTS = new int[BTN_COUNT][4];

    /** Self-test inspection counter: number of guide lines active in the most recent evaluation. */
    public static int lastGuideCount;

    private SmartGuidesHud() {
    }

    public static void clear() {
        activeGuides = CanvasAlign.SnapResult.EMPTY;
        flashUntilMs = 0L;
        barW = 0;
    }

    /**
     * Called inside {@code QuestPanel#draw} right after {@code questX/questY} are computed and before FTB Quests draws
     * the moving green preview boxes, and also before placing moved objects in {@code QuestPanel#mousePressed}.
     */
    public static void snapMovingSelection(QuestPanel panel) {
        QuestScreen qs = ((QuestPanelAccessor) panel).quest_clusters$getQuestScreen();
        if (ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit() || qs.isViewingQuest()) {
            if (System.currentTimeMillis() > flashUntilMs) activeGuides = CanvasAlign.SnapResult.EMPTY;
            return;
        }
        QuestScreenAccessor acc = (QuestScreenAccessor) qs;
        if (!acc.quest_clusters$isMovingObjects()) {
            if (System.currentTimeMillis() > flashUntilMs) {
                activeGuides = CanvasAlign.SnapResult.EMPTY;
            }
            return;
        }
        if (!EditorConfig.SMART_GUIDES.get()) {
            activeGuides = CanvasAlign.SnapResult.EMPTY;
            return;
        }
        Chapter chapter = acc.quest_clusters$getSelectedChapter();
        List<Movable> sel = selectedInChapter(qs, chapter);
        if (chapter == null || sel.isEmpty()) {
            activeGuides = CanvasAlign.SnapResult.EMPTY;
            return;
        }

        double minObjX = Double.POSITIVE_INFINITY, minObjY = Double.POSITIVE_INFINITY;
        for (Movable m : sel) {
            minObjX = Math.min(minObjX, m.getX());
            minObjY = Math.min(minObjY, m.getY());
        }
        QuestPanelAccessor pAcc = (QuestPanelAccessor) panel;
        double qx = pAcc.quest_clusters$getQuestX();
        double qy = pAcc.quest_clusters$getQuestY();

        List<CanvasAlign.Box> movedBoxes = new ArrayList<>(sel.size());
        Set<Long> selectedIds = new HashSet<>();
        for (Movable m : sel) {
            selectedIds.add(m.getMovableID());
            double tx = qx + (m.getX() - minObjX);
            double ty = qy + (m.getY() - minObjY);
            movedBoxes.add(new CanvasAlign.Box(m.getMovableID(), tx, ty, m.getWidth(), m.getHeight()));
        }
        CanvasAlign.Box target = CanvasAlign.boundsOf(movedBoxes);
        List<CanvasAlign.Box> others = stationaryBoxes(chapter, selectedIds);

        boolean allowSnap = !Screen.hasAltDown();
        CanvasAlign.SnapResult res = CanvasAlign.computeGuides(target, others, 0.20D, allowSnap);
        if (allowSnap && (res.dx() != 0D || res.dy() != 0D)) {
            pAcc.quest_clusters$setQuestX(qx + res.dx());
            pAcc.quest_clusters$setQuestY(qy + res.dy());
        }
        activeGuides = res;
        lastGuideCount = res.guides().size() + res.gaps().size();
    }

    /** Executes one of {@link CanvasAlign}'s 9 align/distribute/grid actions on the current selection. */
    public static boolean performAction(QuestScreen qs, int action, boolean fineGrid) {
        if (ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()) return false;
        Chapter chapter = ((QuestScreenAccessor) qs).quest_clusters$getSelectedChapter();
        List<Movable> sel = selectedInChapter(qs, chapter);
        int needed = (action == CanvasAlign.DISTRIBUTE_H || action == CanvasAlign.DISTRIBUTE_V) ? 3 : 2;
        if (chapter == null || sel.size() < needed) return false;

        List<CanvasAlign.Box> boxes = new ArrayList<>(sel.size());
        for (Movable m : sel) {
            boxes.add(new CanvasAlign.Box(m.getMovableID(), m.getX(), m.getY(), m.getWidth(), m.getHeight()));
        }
        List<CanvasAlign.Move> moves = CanvasAlign.apply(action, boxes, fineGrid ? 0.25D : 0.5D);
        Map<Long, double[]> positions = new LinkedHashMap<>();
        for (CanvasAlign.Move mv : moves) positions.put(mv.id(), new double[]{mv.x(), mv.y()});
        EditorActions.move(chapter, positions);
        // Flash a crisp visual guide showing the aligned axis for 0.8 s
        flashAlignedAxis(boxes, moves, action);
        return true;
    }

    private static void flashAlignedAxis(List<CanvasAlign.Box> before, List<CanvasAlign.Move> moves, int action) {
        List<CanvasAlign.Box> after = new ArrayList<>(before.size());
        for (CanvasAlign.Box b : before) {
            double nx = b.x(), ny = b.y();
            for (CanvasAlign.Move mv : moves) {
                if (mv.id() == b.id()) {
                    nx = mv.x();
                    ny = mv.y();
                    break;
                }
            }
            after.add(new CanvasAlign.Box(b.id(), nx, ny, b.w(), b.h()));
        }
        CanvasAlign.Box bounds = CanvasAlign.boundsOf(after);
        List<CanvasAlign.GuideLine> guides = switch (action) {
            case CanvasAlign.ALIGN_LEFT -> List.of(new CanvasAlign.GuideLine(true, bounds.left(), bounds.top() - 0.4, bounds.bottom() + 0.4));
            case CanvasAlign.ALIGN_CENTER_X -> List.of(new CanvasAlign.GuideLine(true, bounds.x(), bounds.top() - 0.4, bounds.bottom() + 0.4));
            case CanvasAlign.ALIGN_RIGHT -> List.of(new CanvasAlign.GuideLine(true, bounds.right(), bounds.top() - 0.4, bounds.bottom() + 0.4));
            case CanvasAlign.ALIGN_TOP -> List.of(new CanvasAlign.GuideLine(false, bounds.top(), bounds.left() - 0.4, bounds.right() + 0.4));
            case CanvasAlign.ALIGN_MIDDLE_Y -> List.of(new CanvasAlign.GuideLine(false, bounds.y(), bounds.left() - 0.4, bounds.right() + 0.4));
            case CanvasAlign.ALIGN_BOTTOM -> List.of(new CanvasAlign.GuideLine(false, bounds.bottom(), bounds.left() - 0.4, bounds.right() + 0.4));
            default -> List.of();
        };
        activeGuides = new CanvasAlign.SnapResult(0D, 0D, guides, List.of());
        lastGuideCount = guides.size();
        flashUntilMs = System.currentTimeMillis() + 800L;
    }

    /** Renders active Smart Guides on the canvas plus the floating Align & Distribute bar at top-centre. */
    public static void renderForeground(GuiGraphics g, QuestScreen qs, int mouseX, int mouseY) {
        barW = 0;
        if (ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit() || qs.isViewingQuest()
                || qs.anyModalPanelOpen()) {
            return;
        }
        Chapter chapter = ((QuestScreenAccessor) qs).quest_clusters$getSelectedChapter();
        if (chapter == null) return;

        if (System.currentTimeMillis() > flashUntilMs && !((QuestScreenAccessor) qs).quest_clusters$isMovingObjects()) {
            activeGuides = CanvasAlign.SnapResult.EMPTY;
        }
        if (EditorConfig.SMART_GUIDES.get() && (!activeGuides.guides().isEmpty() || !activeGuides.gaps().isEmpty())) {
            drawSmartGuides(g, qs.questPanel, activeGuides);
        }

        List<Movable> sel = selectedInChapter(qs, chapter);
        if (sel.size() >= 2 && !((QuestScreenAccessor) qs).quest_clusters$isMovingObjects()) {
            drawAlignToolbar(g, qs, sel.size(), mouseX, mouseY);
        }
    }

    public static boolean mousePressed(QuestScreen qs, MouseButton button) {
        if (barW <= 0 || !button.isLeft() || qs.anyModalPanelOpen() || qs.isViewingQuest()) return false;
        int mx = qs.getMouseX(), my = qs.getMouseY();
        if (mx < barX || mx >= barX + barW || my < barY || my >= barY + barH) return false;

        Chapter chapter = ((QuestScreenAccessor) qs).quest_clusters$getSelectedChapter();
        int count = selectedInChapter(qs, chapter).size();
        for (int i = 0; i < BTN_COUNT; i++) {
            int[] r = BTN_RECTS[i];
            if (mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3]) {
                boolean enabled = (i == CanvasAlign.DISTRIBUTE_H || i == CanvasAlign.DISTRIBUTE_V) ? count >= 3 : count >= 2;
                if (enabled) {
                    Minecraft.getInstance().getSoundManager().play(
                            SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.1F));
                    if (i == 9) {
                        com.questclusters.editor.client.CanvasEdit.autoLayoutSelection(
                                qs, com.questclusters.editor.data.QuestAutoLayout.HORIZONTAL_LR);
                    } else if (i == 10) {
                        com.questclusters.editor.client.CanvasEdit.autoLayoutSelection(
                                qs, com.questclusters.editor.data.QuestAutoLayout.VERTICAL_TB);
                    } else {
                        performAction(qs, i, Screen.hasShiftDown());
                    }
                }
                return true;
            }
        }
        return true;
    }

    private static void drawSmartGuides(GuiGraphics g, QuestPanel panel, CanvasAlign.SnapResult res) {
        Font font = Minecraft.getInstance().font;
        g.pose().pushPose();
        g.pose().translate(0F, 0F, 350F);

        int px0 = CanvasCoords.panelScreenX(panel), py0 = CanvasCoords.panelScreenY(panel);
        int px1 = px0 + panel.width, py1 = py0 + panel.height;

        for (CanvasAlign.GuideLine gl : res.guides()) {
            if (gl.vertical()) {
                int sx = CanvasCoords.toScreenX(panel, gl.pos());
                if (sx < px0 || sx >= px1) continue;
                int sy0 = Math.max(py0, CanvasCoords.toScreenY(panel, gl.spanMin()));
                int sy1 = Math.min(py1, CanvasCoords.toScreenY(panel, gl.spanMax()));
                if (sy1 > sy0) {
                    g.fill(sx, sy0, sx + 1, sy1, MAGENTA);
                    drawCross(g, sx, sy0, MAGENTA);
                    drawCross(g, sx, sy1, MAGENTA);
                }
            } else {
                int sy = CanvasCoords.toScreenY(panel, gl.pos());
                if (sy < py0 || sy >= py1) continue;
                int sx0 = Math.max(px0, CanvasCoords.toScreenX(panel, gl.spanMin()));
                int sx1 = Math.min(px1, CanvasCoords.toScreenX(panel, gl.spanMax()));
                if (sx1 > sx0) {
                    g.fill(sx0, sy, sx1, sy + 1, MAGENTA);
                    drawCross(g, sx0, sy, MAGENTA);
                    drawCross(g, sx1, sy, MAGENTA);
                }
            }
        }

        for (CanvasAlign.EqualGap eg : res.gaps()) {
            String badge = String.format(Locale.ROOT, "%.2g", eg.gap());
            if (eg.horizontal()) {
                int sy = CanvasCoords.toScreenY(panel, eg.crossPos());
                if (sy < py0 || sy >= py1) continue;
                drawDimensionSpanH(g, font, CanvasCoords.toScreenX(panel, eg.firstStart()),
                        CanvasCoords.toScreenX(panel, eg.firstEnd()), sy, badge);
                drawDimensionSpanH(g, font, CanvasCoords.toScreenX(panel, eg.secondStart()),
                        CanvasCoords.toScreenX(panel, eg.secondEnd()), sy, badge);
            } else {
                int sx = CanvasCoords.toScreenX(panel, eg.crossPos());
                if (sx < px0 || sx >= px1) continue;
                drawDimensionSpanV(g, font, sx, CanvasCoords.toScreenY(panel, eg.firstStart()),
                        CanvasCoords.toScreenY(panel, eg.firstEnd()), badge);
                drawDimensionSpanV(g, font, sx, CanvasCoords.toScreenY(panel, eg.secondStart()),
                        CanvasCoords.toScreenY(panel, eg.secondEnd()), badge);
            }
        }
        g.pose().popPose();
    }

    private static void drawCross(GuiGraphics g, int x, int y, int col) {
        g.fill(x - 2, y, x + 3, y + 1, col);
        g.fill(x, y - 2, x + 1, y + 3, col);
    }

    private static void drawDimensionSpanH(GuiGraphics g, Font font, int x0, int x1, int y, String label) {
        if (x1 - x0 < 6) return;
        g.fill(x0, y, x1, y + 1, CYAN);
        g.fill(x0, y - 3, x0 + 1, y + 4, CYAN);
        g.fill(x1 - 1, y - 3, x1, y + 4, CYAN);
        int tw = font.width(label) + 4;
        int mx = (x0 + x1 - tw) / 2;
        g.fill(mx, y - 12, mx + tw, y - 2, 0xD810141C);
        g.renderOutline(mx, y - 12, tw, 10, 0x9900E5FF);
        g.drawString(font, label, mx + 2, y - 11, CYAN, false);
    }

    private static void drawDimensionSpanV(GuiGraphics g, Font font, int x, int y0, int y1, String label) {
        if (y1 - y0 < 6) return;
        g.fill(x, y0, x + 1, y1, CYAN);
        g.fill(x - 3, y0, x + 4, y0 + 1, CYAN);
        g.fill(x - 3, y1 - 1, x + 4, y1, CYAN);
        int tw = font.width(label) + 4;
        int my = (y0 + y1 - 10) / 2;
        g.fill(x + 4, my, x + 4 + tw, my + 10, 0xD810141C);
        g.renderOutline(x + 4, my, tw, 10, 0x9900E5FF);
        g.drawString(font, label, x + 6, my + 1, CYAN, false);
    }

    private static void drawAlignToolbar(GuiGraphics g, QuestScreen qs, int selCount, int mouseX, int mouseY) {
        Font font = Minecraft.getInstance().font;
        int btnS = 16, gap = 2, sepSpace = 7;
        // 3 horiz align + sep + 3 vert align + sep + 3 distribute/grid + sep + 2 DAG auto-layout
        int totalW = 8 + BTN_COUNT * btnS + 7 * gap + 3 * sepSpace;
        int totalH = 22;

        int leftBound = Math.max(4, CanvasCoords.chapterPanelRight(qs) + 6);
        // the layers and the quest chain share the right edge; one of them is open at most
        int rightBound = qs.width - Math.max(LayersPanel.dockedWidth(qs), QuestChainHud.dockedWidth()) - 26;
        int cx = (leftBound + Math.max(leftBound + totalW, rightBound)) / 2;
        barX = Math.max(leftBound, cx - totalW / 2);
        barY = 6;
        barW = totalW;
        barH = totalH;

        g.pose().pushPose();
        g.pose().translate(0F, 0F, 400F);

        // Drop shadow + dark glass capsule
        g.fill(barX + 1, barY + 2, barX + barW + 1, barY + barH + 2, 0x66000000);
        g.fill(barX, barY, barX + barW, barY + barH, BAR_BG);
        g.renderOutline(barX, barY, barW, barH, BAR_BORDER);

        int bx = barX + 4;
        int by = barY + 3;
        int hovered = -1;
        for (int i = 0; i < BTN_COUNT; i++) {
            if (i == 3 || i == 6 || i == 9) {
                g.fill(bx + 2, barY + 4, bx + 3, barY + barH - 4, 0x33FFFFFF);
                bx += sepSpace;
            }
            BTN_RECTS[i][0] = bx;
            BTN_RECTS[i][1] = by;
            BTN_RECTS[i][2] = btnS;
            BTN_RECTS[i][3] = btnS;
            boolean enabled = (i == CanvasAlign.DISTRIBUTE_H || i == CanvasAlign.DISTRIBUTE_V) ? selCount >= 3 : true;
            boolean hover = mouseX >= bx && mouseX < bx + btnS && mouseY >= by && mouseY < by + btnS;
            if (hover) hovered = i;
            if (hover && enabled) {
                g.fill(bx, by, bx + btnS, by + btnS, ACCENT_BLUE);
            } else if (hover) {
                g.fill(bx, by, bx + btnS, by + btnS, 0x33FFFFFF);
            }
            int iconCol = !enabled ? 0x559AA4B2 : (hover ? 0xFFFFFFFF : 0xFFD8E0EA);
            drawAlignGlyph(g, i, bx + 3, by + 3, iconCol);
            bx += btnS + gap;
        }

        if (hovered >= 0) {
            boolean enabled = (hovered == CanvasAlign.DISTRIBUTE_H || hovered == CanvasAlign.DISTRIBUTE_V) ? selCount >= 3 : true;
            String tipKey = hovered == 9 ? "quest_clusters_editor.auto_layout.horizontal"
                    : hovered == 10 ? "quest_clusters_editor.auto_layout.vertical"
                    : "quest_clusters_editor.align." + CanvasAlign.ACTION_KEYS[hovered];
            Component tip = Component.translatable(tipKey);
            if (!enabled) {
                tip = tip.copy().append(Component.literal(" "))
                        .append(Component.translatable("quest_clusters_editor.align.need_three"));
            }
            int tw = font.width(tip) + 10;
            int tx = Math.max(4, Math.min(qs.width - tw - 4, BTN_RECTS[hovered][0] + btnS / 2 - tw / 2));
            int ty = barY + barH + 3;
            g.fill(tx, ty, tx + tw, ty + 13, 0xEE111319);
            g.renderOutline(tx, ty, tw, 13, 0x66FFFFFF);
            g.drawString(font, tip, tx + 5, ty + 3, enabled ? 0xFFFFFFFF : 0xFFAAAAAA, false);
        }
        g.pose().popPose();
    }

    /** Crisp 10x10 Adobe Illustrator-style vector alignment glyphs. */
    private static void drawAlignGlyph(GuiGraphics g, int idx, int x, int y, int c) {
        switch (idx) {
            case CanvasAlign.ALIGN_LEFT -> {
                g.fill(x, y, x + 1, y + 10, c);
                g.fill(x + 2, y + 2, x + 9, y + 4, c);
                g.fill(x + 2, y + 6, x + 7, y + 8, c);
            }
            case CanvasAlign.ALIGN_CENTER_X -> {
                g.fill(x + 5, y, x + 6, y + 10, c);
                g.fill(x + 1, y + 2, x + 10, y + 4, c);
                g.fill(x + 3, y + 6, x + 8, y + 8, c);
            }
            case CanvasAlign.ALIGN_RIGHT -> {
                g.fill(x + 9, y, x + 10, y + 10, c);
                g.fill(x + 1, y + 2, x + 8, y + 4, c);
                g.fill(x + 3, y + 6, x + 8, y + 8, c);
            }
            case CanvasAlign.ALIGN_TOP -> {
                g.fill(x, y, x + 10, y + 1, c);
                g.fill(x + 2, y + 2, x + 4, y + 9, c);
                g.fill(x + 6, y + 2, x + 8, y + 7, c);
            }
            case CanvasAlign.ALIGN_MIDDLE_Y -> {
                g.fill(x, y + 5, x + 10, y + 6, c);
                g.fill(x + 2, y + 1, x + 4, y + 10, c);
                g.fill(x + 6, y + 3, x + 8, y + 8, c);
            }
            case CanvasAlign.ALIGN_BOTTOM -> {
                g.fill(x, y + 9, x + 10, y + 10, c);
                g.fill(x + 2, y + 1, x + 4, y + 8, c);
                g.fill(x + 6, y + 3, x + 8, y + 8, c);
            }
            case CanvasAlign.DISTRIBUTE_H -> {
                g.fill(x, y + 1, x + 1, y + 9, c);
                g.fill(x + 9, y + 1, x + 10, y + 9, c);
                g.fill(x + 4, y + 2, x + 6, y + 8, c);
            }
            case CanvasAlign.DISTRIBUTE_V -> {
                g.fill(x + 1, y, x + 9, y + 1, c);
                g.fill(x + 1, y + 9, x + 9, y + 10, c);
                g.fill(x + 2, y + 4, x + 8, y + 6, c);
            }
            case CanvasAlign.SNAP_GRID -> {
                g.renderOutline(x, y, 10, 10, c);
                g.fill(x + 5, y + 1, x + 6, y + 9, c);
                g.fill(x + 1, y + 5, x + 9, y + 6, c);
            }
            case 9 -> {
                // Horizontal DAG tree glyph (root on left -> 2 branches on right)
                g.fill(x, y + 4, x + 3, y + 7, c);
                g.fill(x + 3, y + 5, x + 6, y + 6, c);
                g.fill(x + 5, y + 2, x + 6, y + 9, c);
                g.fill(x + 7, y + 1, x + 10, y + 4, c);
                g.fill(x + 7, y + 7, x + 10, y + 10, c);
            }
            case 10 -> {
                // Vertical DAG tree glyph (root on top -> 2 branches on bottom)
                g.fill(x + 4, y, x + 7, y + 3, c);
                g.fill(x + 5, y + 3, x + 6, y + 6, c);
                g.fill(x + 2, y + 5, x + 9, y + 6, c);
                g.fill(x + 1, y + 7, x + 4, y + 10, c);
                g.fill(x + 7, y + 7, x + 10, y + 10, c);
            }
            default -> {
            }
        }
    }

    public static List<Movable> selectedInChapter(QuestScreen qs, Chapter chapter) {
        if (chapter == null) return List.of();
        List<Movable> out = new ArrayList<>();
        for (Movable m : new LinkedHashSet<>(((QuestScreenAccessor) qs).quest_clusters$getSelectedObjects())) {
            if (m != null && m.getChapter() == chapter
                    && (m instanceof Quest || m instanceof QuestLink || m instanceof ChapterImage)) {
                out.add(m);
            }
        }
        return out;
    }

    private static List<CanvasAlign.Box> stationaryBoxes(Chapter chapter, Set<Long> skipIds) {
        List<CanvasAlign.Box> out = new ArrayList<>();
        for (Quest q : chapter.getQuests()) {
            if (!skipIds.contains(q.id) && !ClusterViewState.isHidden(q.id)) {
                out.add(new CanvasAlign.Box(q.id, q.getX(), q.getY(), q.getWidth(), q.getHeight()));
            }
        }
        for (QuestLink l : chapter.getQuestLinks()) {
            if (!skipIds.contains(l.id) && !ClusterViewState.isHidden(l.id)) {
                out.add(new CanvasAlign.Box(l.id, l.getX(), l.getY(), l.getWidth(), l.getHeight()));
            }
        }
        for (ChapterImage img : chapter.getImages()) {
            long id = Ftbq.id(img);
            if (!skipIds.contains(id) && !ClusterViewState.isHiddenImage(id)) {
                out.add(new CanvasAlign.Box(id, img.getX(), img.getY(), img.getWidth(), img.getHeight()));
            }
        }
        for (QuestCluster c : ClientClusters.store().byChapter(chapter.id)) {
            if (!ClusterViewState.isExpanded(c)) {
                out.add(new CanvasAlign.Box(c.id(), c.x(), c.y(), c.width(), c.height()));
            }
        }
        return out;
    }
}
