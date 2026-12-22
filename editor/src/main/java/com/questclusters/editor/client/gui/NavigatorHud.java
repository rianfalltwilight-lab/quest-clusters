package com.questclusters.editor.client.gui;

import com.questclusters.client.ClientClusters;
import com.questclusters.data.QuestCluster;
import com.questclusters.editor.EditorConfig;
import com.questclusters.editor.client.EditorKeys;
import com.questclusters.mixin.client.QuestPanelAccessor;
import com.questclusters.mixin.client.QuestScreenAccessor;
import dev.ftb.mods.ftblibrary.ui.input.Key;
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
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Adobe-style bottom-right Navigator minimap ({@code F8}): renders a live bird's-eye overview of clusters, quests,
 * images, and the active viewport rectangle; supports click-and-drag instant canvas panning plus quick toggles for
 * zoom, Smart Guides, Eyedropper ({@code I}), and Layers ({@code F7}).
 */
public final class NavigatorHud {
    private static final int DEFAULT_W = 148;
    private static final int EXPANDED_H = 104;
    private static final int PILL_H = 16;

    private static boolean minimized = true;
    private static boolean draggingMap;

    private static int nx, ny, nw, nh;
    private static int mapX, mapY, mapW, mapH;
    private static double worldX0, worldY0, worldScale;

    private static final int[] MINIMIZE_BTN = new int[4];
    private static final int[] ZOOM_OUT_BTN = new int[4];
    private static final int[] ZOOM_PCT_BTN = new int[4];
    private static final int[] ZOOM_IN_BTN = new int[4];
    private static final int[] GUIDES_BTN = new int[4];
    private static final int[] EYEDROP_BTN = new int[4];
    private static final int[] LAYERS_BTN = new int[4];

    /** Self-test inspection counter: true if the minimap rendered in the last frame. */
    public static boolean lastRendered;

    private NavigatorHud() {
    }

    public static void clear() {
        minimized = true;
        draggingMap = false;
        nw = 0;
        lastRendered = false;
    }

    public static boolean isMinimized() {
        return minimized;
    }

    public static void setMinimized(boolean min) {
        minimized = min;
        if (min) draggingMap = false;
    }

    public static boolean isVisible(QuestScreen qs) {
        return EditorConfig.NAVIGATOR.get() && !FloatingPanel.NAVIGATOR.isOff()
                && ClientQuestFile.INSTANCE != null && ClientQuestFile.INSTANCE.canEdit()
                && !qs.isViewingQuest() && !qs.anyModalPanelOpen()
                && ((QuestScreenAccessor) qs).quest_clusters$getSelectedChapter() != null;
    }

    /** Vertical space reserved at the bottom-right so {@link LayersPanel} stacks cleanly above the Navigator. */
    public static int reservedBottomHeight(QuestScreen qs) {
        if (!isVisible(qs)) return 6;
        return (minimized ? PILL_H : EXPANDED_H) + 8;
    }

    public static boolean isMouseInside(QuestScreen qs, int mx, int my) {
        return isVisible(qs) && nw > 0 && mx >= nx && mx < nx + nw && my >= ny && my < ny + nh;
    }

    public static void renderForeground(GuiGraphics g, QuestScreen qs, int mouseX, int mouseY) {
        nw = 0;
        mapW = 0;
        lastRendered = false;
        MINIMIZE_BTN[2] = ZOOM_OUT_BTN[2] = ZOOM_PCT_BTN[2] = ZOOM_IN_BTN[2] = 0;
        GUIDES_BTN[2] = EYEDROP_BTN[2] = LAYERS_BTN[2] = 0;
        if (!isVisible(qs)) {
            draggingMap = false;
            return;
        }
        if (draggingMap && org.lwjgl.glfw.GLFW.glfwGetMouseButton(
                Minecraft.getInstance().getWindow().getWindow(), GLFW.GLFW_MOUSE_BUTTON_LEFT) != GLFW.GLFW_PRESS) {
            draggingMap = false;
        }

        Font font = Minecraft.getInstance().font;
        int zoomPct = Math.round(qs.getZoom() * 100F / 16F);

        g.pose().pushPose();
        g.pose().translate(0F, 0F, 405F);

        if (minimized) {
            String text = "▣ " + zoomPct + "%";
            nw = Math.max(58, font.width(text) + 28);
            nh = PILL_H;
            nx = qs.width - nw - 22;
            ny = qs.height - nh - 6;
            g.fill(nx + 1, ny + 1, nx + nw + 1, ny + nh + 1, 0x55000000);
            g.fill(nx, ny, nx + nw, ny + nh, 0xE816181F);
            g.renderOutline(nx, ny, nw, nh, 0x55FFFFFF);
            setBox(MINIMIZE_BTN, nx, ny, nw - 16, nh);
            boolean hov = inside(mouseX, mouseY, MINIMIZE_BTN);
            g.drawString(font, text, nx + 5, ny + 4, hov ? 0xFFFFFFFF : 0xFFD0DAE8, false);

            // Quick F7 Layers button even when minimized
            setBox(LAYERS_BTN, nx + nw - 15, ny + 2, 13, 12);
            boolean hl = inside(mouseX, mouseY, LAYERS_BTN);
            if (LayersPanel.isOpen() || hl) {
                g.fill(LAYERS_BTN[0], LAYERS_BTN[1], LAYERS_BTN[0] + 13, LAYERS_BTN[1] + 12,
                        LayersPanel.isOpen() ? 0xCC2680EB : 0x33FFFFFF);
            }
            g.drawCenteredString(font, "≡", LAYERS_BTN[0] + 6, LAYERS_BTN[1] + 2, 0xFFFFFFFF);
            g.pose().popPose();
            lastRendered = true;
            return;
        }

        nw = QuestChainHud.isSidebarOpen() ? QuestChainHud.PANEL_W : (LayersPanel.isOpen() ? LayersPanel.PANEL_W : DEFAULT_W);
        nh = EXPANDED_H;
        nx = qs.width - nw - 22;
        ny = qs.height - nh - 6;

        // Outer frame
        g.fill(nx + 2, ny + 2, nx + nw + 2, ny + nh + 2, 0x66000000);
        g.fill(nx, ny, nx + nw, ny + nh, 0xEC15171E);
        g.fill(nx, ny, nx + nw, ny + 14, 0xF41D202A);
        g.renderOutline(nx, ny, nw, nh, 0x55FFFFFF);

        // Header
        String title = font.plainSubstrByWidth(
                Component.translatable("quest_clusters_editor.navigator.title").getString(), nw - 22);
        g.drawString(font, title, nx + 5, ny + 3, 0xFFD8E0EC, false);
        setBox(MINIMIZE_BTN, nx + nw - 14, ny + 1, 12, 12);
        boolean hMin = inside(mouseX, mouseY, MINIMIZE_BTN);
        if (hMin) g.fill(MINIMIZE_BTN[0], MINIMIZE_BTN[1], MINIMIZE_BTN[0] + 12, MINIMIZE_BTN[1] + 12, 0x33FFFFFF);
        g.drawCenteredString(font, "−", MINIMIZE_BTN[0] + 6, MINIMIZE_BTN[1] + 2, hMin ? 0xFFFFFFFF : 0xFF9AA4B2);

        // Minimap canvas viewport
        mapX = nx + 4;
        mapY = ny + 16;
        mapW = nw - 8;
        mapH = nh - 34;
        g.fill(mapX, mapY, mapX + mapW, mapY + mapH, 0xF00B0D12);
        g.renderOutline(mapX, mapY, mapW, mapH, 0x33FFFFFF);

        Chapter chapter = ((QuestScreenAccessor) qs).quest_clusters$getSelectedChapter();
        drawMiniWorld(g, qs, chapter);

        if (draggingMap) {
            panToMouse(qs, mouseX, mouseY);
        }

        // Footer bar: [- 100% +] on left, [╬ | I | ≡] quick tools on right
        int fy = ny + nh - 15;
        setBox(ZOOM_OUT_BTN, nx + 4, fy, 11, 12);
        drawTinyButton(g, font, ZOOM_OUT_BTN, "−", false, mouseX, mouseY, 0xFF2680EB);

        String pctStr = zoomPct + "%";
        int pctW = Math.max(26, font.width(pctStr) + 4);
        setBox(ZOOM_PCT_BTN, nx + 16, fy, pctW, 12);
        boolean hPct = inside(mouseX, mouseY, ZOOM_PCT_BTN);
        g.drawCenteredString(font, pctStr, nx + 16 + pctW / 2, fy + 2, hPct ? 0xFFFFFFFF : 0xFFAAB4C4);

        setBox(ZOOM_IN_BTN, nx + 17 + pctW, fy, 11, 12);
        drawTinyButton(g, font, ZOOM_IN_BTN, "+", false, mouseX, mouseY, 0xFF2680EB);

        // Right-aligned tool pills: Smart Guides (╬), Eyedropper (I), Layers (≡)
        int rx = nx + nw - 4;
        setBox(LAYERS_BTN, rx - 13, fy, 13, 12);
        drawTinyButton(g, font, LAYERS_BTN, "≡", LayersPanel.isOpen(), mouseX, mouseY, 0xCC2680EB);
        setBox(EYEDROP_BTN, rx - 28, fy, 13, 12);
        drawTinyButton(g, font, EYEDROP_BTN, "I", StyleEyedropper.isActive(), mouseX, mouseY, 0xCC00B8D4);
        setBox(GUIDES_BTN, rx - 43, fy, 13, 12);
        drawTinyButton(g, font, GUIDES_BTN, "╬", EditorConfig.SMART_GUIDES.get(), mouseX, mouseY, 0xCCD829A8);

        // Tooltip for hovered footer tool button
        Component tip = null;
        if (inside(mouseX, mouseY, GUIDES_BTN)) {
            tip = Component.translatable("quest_clusters_editor.navigator.guides",
                    Component.translatable(EditorConfig.SMART_GUIDES.get() ? "quest_clusters_editor.on" : "quest_clusters_editor.off"));
        } else if (inside(mouseX, mouseY, EYEDROP_BTN)) {
            tip = Component.translatable("quest_clusters_editor.navigator.eyedropper");
        } else if (inside(mouseX, mouseY, LAYERS_BTN)) {
            tip = Component.translatable("quest_clusters_editor.navigator.layers");
        }
        if (tip != null) {
            int tw = font.width(tip) + 8;
            int tx = Math.max(4, Math.min(qs.width - tw - 4, mouseX - tw / 2));
            int ty = ny - 15;
            g.fill(tx, ty, tx + tw, ty + 13, 0xEE111319);
            g.renderOutline(tx, ty, tw, 13, 0x66FFFFFF);
            g.drawString(font, tip, tx + 4, ty + 3, 0xFFFFFFFF, false);
        }

        g.pose().popPose();
        lastRendered = true;
    }

    private static void drawMiniWorld(GuiGraphics g, QuestScreen qs, Chapter chapter) {
        QuestPanel panel = qs.questPanel;
        QuestPanelAccessor pAcc = (QuestPanelAccessor) panel;
        double cell = CanvasCoords.cell(panel);

        // Viewport bounds in canvas coordinates
        double viewX0 = pAcc.quest_clusters$getQuestMinX() + panel.getScrollX() / cell;
        double viewY0 = pAcc.quest_clusters$getQuestMinY() + panel.getScrollY() / cell;
        double viewW = panel.width / cell;
        double viewH = panel.height / cell;

        double minX = viewX0, minY = viewY0, maxX = viewX0 + viewW, maxY = viewY0 + viewH;
        for (Quest q : chapter.getQuests()) {
            minX = Math.min(minX, q.getX() - q.getWidth());
            maxX = Math.max(maxX, q.getX() + q.getWidth());
            minY = Math.min(minY, q.getY() - q.getHeight());
            maxY = Math.max(maxY, q.getY() + q.getHeight());
        }
        for (QuestLink l : chapter.getQuestLinks()) {
            minX = Math.min(minX, l.getX() - l.getWidth());
            maxX = Math.max(maxX, l.getX() + l.getWidth());
            minY = Math.min(minY, l.getY() - l.getHeight());
            maxY = Math.max(maxY, l.getY() + l.getHeight());
        }
        for (QuestCluster c : ClientClusters.store().byChapter(chapter.id)) {
            minX = Math.min(minX, c.x() - c.width());
            maxX = Math.max(maxX, c.x() + c.width());
            minY = Math.min(minY, c.y() - c.height());
            maxY = Math.max(maxY, c.y() + c.height());
        }
        double pad = 2.0D;
        minX -= pad;
        minY -= pad;
        maxX += pad;
        maxY += pad;

        double spanX = Math.max(4D, maxX - minX);
        double spanY = Math.max(4D, maxY - minY);
        int innerW = Math.max(10, mapW - 6);
        int innerH = Math.max(10, mapH - 6);
        worldScale = Math.min(innerW / spanX, innerH / spanY);
        worldX0 = (minX + maxX) * 0.5D - (mapW * 0.5D) / worldScale;
        worldY0 = (minY + maxY) * 0.5D - (mapH * 0.5D) / worldScale;

        // Subtle origin axes (0, 0)
        int ox = toMapX(0D), oy = toMapY(0D);
        if (ox > mapX && ox < mapX + mapW - 1) g.fill(ox, mapY + 1, ox + 1, mapY + mapH - 1, 0x1AFFFFFF);
        if (oy > mapY && oy < mapY + mapH - 1) g.fill(mapX + 1, oy, mapX + mapW - 1, oy + 1, 0x1AFFFFFF);

        // 1. Cluster colour zones
        for (QuestCluster c : ClientClusters.store().byChapter(chapter.id)) {
            int cx0 = clampX(toMapX(c.x() - c.width() * 0.5D));
            int cy0 = clampY(toMapY(c.y() - c.height() * 0.5D));
            int cx1 = clampX(toMapX(c.x() + c.width() * 0.5D));
            int cy1 = clampY(toMapY(c.y() + c.height() * 0.5D));
            if (cx1 <= cx0) cx1 = Math.min(mapX + mapW - 1, cx0 + 2);
            if (cy1 <= cy0) cy1 = Math.min(mapY + mapH - 1, cy0 + 2);
            int rgb = c.color() & 0xFFFFFF;
            g.fill(cx0, cy0, cx1, cy1, 0x48000000 | rgb);
            if (cx1 - cx0 >= 3 && cy1 - cy0 >= 3) {
                g.renderOutline(cx0, cy0, cx1 - cx0, cy1 - cy0, 0xAA000000 | rgb);
            }
        }

        // 2. Chapter images (subtle slate blocks)
        if (!LayersPanel.isMediaHiddenOnCanvas()) {
            for (ChapterImage img : chapter.getImages()) {
                int ix0 = clampX(toMapX(img.getX() - img.getWidth() * 0.5D));
                int iy0 = clampY(toMapY(img.getY() - img.getHeight() * 0.5D));
                int ix1 = clampX(toMapX(img.getX() + img.getWidth() * 0.5D));
                int iy1 = clampY(toMapY(img.getY() + img.getHeight() * 0.5D));
                if (ix1 > ix0 && iy1 > iy0) {
                    g.fill(ix0, iy0, ix1, iy1, 0x2268829E);
                }
            }
        }

        // 3. Quests & links (selected ones glow gold/cyan)
        List<Movable> selList = ((QuestScreenAccessor) qs).quest_clusters$getSelectedObjects();
        Set<Movable> sel = new HashSet<>(selList);
        for (Quest q : chapter.getQuests()) {
            drawMiniDot(g, q.getX(), q.getY(), sel.contains(q) ? 0xFFFFD86B : 0xFFC8D6E6, sel.contains(q) ? 3 : 2);
        }
        for (QuestLink l : chapter.getQuestLinks()) {
            drawMiniDot(g, l.getX(), l.getY(), sel.contains(l) ? 0xFFFFD86B : 0xFF88B4DC, 2);
        }

        // 4. Current screen viewport rectangle (Adobe Coral Red / Cyan while dragging)
        int vx0 = clampX(toMapX(viewX0));
        int vy0 = clampY(toMapY(viewY0));
        int vx1 = clampX(toMapX(viewX0 + viewW));
        int vy1 = clampY(toMapY(viewY0 + viewH));
        int vw = Math.max(3, Math.min(mapX + mapW - 1 - vx0, vx1 - vx0));
        int vh = Math.max(3, Math.min(mapY + mapH - 1 - vy0, vy1 - vy0));
        int vCol = draggingMap ? 0xFF00E5FF : 0xFFFF4D5E;
        g.fill(vx0, vy0, vx0 + vw, vy0 + vh, (vCol & 0x00FFFFFF) | 0x1A000000);
        g.renderOutline(vx0, vy0, vw, vh, vCol);
    }

    private static void drawMiniDot(GuiGraphics g, double cx, double cy, int argb, int size) {
        int px = toMapX(cx) - size / 2;
        int py = toMapY(cy) - size / 2;
        if (px >= mapX + 1 && px + size <= mapX + mapW - 1 && py >= mapY + 1 && py + size <= mapY + mapH - 1) {
            g.fill(px, py, px + size, py + size, argb);
        }
    }

    private static int toMapX(double cx) {
        return mapX + (int) Math.round((cx - worldX0) * worldScale);
    }

    private static int toMapY(double cy) {
        return mapY + (int) Math.round((cy - worldY0) * worldScale);
    }

    private static int clampX(int x) {
        return Mth.clamp(x, mapX + 1, mapX + mapW - 1);
    }

    private static int clampY(int y) {
        return Mth.clamp(y, mapY + 1, mapY + mapH - 1);
    }

    public static boolean mousePressed(QuestScreen qs, MouseButton button) {
        if (!isVisible(qs) || nw <= 0) return false;
        int mx = qs.getMouseX(), my = qs.getMouseY();
        if (mx < nx || mx >= nx + nw || my < ny || my >= ny + nh) return false;
        if (!button.isLeft()) return true;

        if (inside(mx, my, MINIMIZE_BTN)) {
            setMinimized(!minimized);
            playClick();
            return true;
        }
        if (inside(mx, my, LAYERS_BTN)) {
            LayersPanel.toggle();
            playClick();
            return true;
        }
        if (minimized) return true;

        if (inside(mx, my, ZOOM_OUT_BTN)) {
            qs.addZoom(-4D);
            playClick();
            return true;
        }
        if (inside(mx, my, ZOOM_PCT_BTN)) {
            int diff = 16 - qs.getZoom();
            if (diff != 0) qs.addZoom(diff);
            playClick();
            return true;
        }
        if (inside(mx, my, ZOOM_IN_BTN)) {
            qs.addZoom(4D);
            playClick();
            return true;
        }
        if (inside(mx, my, GUIDES_BTN)) {
            boolean next = !EditorConfig.SMART_GUIDES.get();
            EditorConfig.SMART_GUIDES.set(next);
            EditorConfig.SPEC.save();
            playClick();
            return true;
        }
        if (inside(mx, my, EYEDROP_BTN)) {
            StyleEyedropper.setActive(!StyleEyedropper.isActive());
            playClick();
            return true;
        }
        if (mapW > 0 && mx >= mapX && mx < mapX + mapW && my >= mapY && my < mapY + mapH) {
            draggingMap = true;
            panToMouse(qs, mx, my);
            return true;
        }
        return true;
    }

    public static void mouseReleased() {
        draggingMap = false;
    }

    public static boolean keyPressed(QuestScreen qs, Key key) {
        if (ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()
                || !EditorKeys.onCanvas(qs)) {
            return false;
        }
        if (key.is(GLFW.GLFW_KEY_F8)) {
            if (FloatingPanel.NAVIGATOR.isOff()) {
                FloatingPanel.NAVIGATOR.opened();
                setMinimized(false);
            } else if (!EditorConfig.NAVIGATOR.get()) {
                EditorConfig.NAVIGATOR.set(true);
                EditorConfig.SPEC.save();
                setMinimized(false);
            } else {
                setMinimized(!minimized);
            }
            playClick();
            return true;
        }
        return false;
    }

    private static void panToMouse(QuestScreen qs, int mx, int my) {
        if (worldScale <= 1e-6) return;
        double targetX = worldX0 + (Mth.clamp(mx, mapX, mapX + mapW) - mapX) / worldScale;
        double targetY = worldY0 + (Mth.clamp(my, mapY, mapY + mapH) - mapY) / worldScale;
        qs.questPanel.scrollTo(targetX, targetY);
    }

    private static void drawTinyButton(GuiGraphics g, Font font, int[] box, String label, boolean active,
                                       int mx, int my, int activeBg) {
        boolean hov = inside(mx, my, box);
        if (active) {
            g.fill(box[0], box[1], box[0] + box[2], box[1] + box[3], activeBg);
        } else if (hov) {
            g.fill(box[0], box[1], box[0] + box[2], box[1] + box[3], 0x33FFFFFF);
        } else {
            g.fill(box[0], box[1], box[0] + box[2], box[1] + box[3], 0x1AFFFFFF);
        }
        g.renderOutline(box[0], box[1], box[2], box[3], active ? 0xAAFFFFFF : 0x33FFFFFF);
        g.drawCenteredString(font, label, box[0] + box[2] / 2, box[1] + 2,
                active || hov ? 0xFFFFFFFF : 0xFFAAB4C4);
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

    private static void playClick() {
        var mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.15F));
        }
    }
}
