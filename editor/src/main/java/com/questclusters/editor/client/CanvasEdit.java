package com.questclusters.editor.client;

import com.questclusters.platform.Ftbq;
import com.questclusters.platform.Rl;
import com.questclusters.editor.data.CanvasElement;
import com.questclusters.mixin.client.QuestScreenAccessor;
import dev.ftb.mods.ftblibrary.config.ConfigGroup;
import dev.ftb.mods.ftblibrary.config.NameMap;
import dev.ftb.mods.ftblibrary.config.ui.EditConfigScreen;
import dev.ftb.mods.ftblibrary.icon.Icons;
import dev.ftb.mods.ftblibrary.ui.misc.SimpleToast;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.ChapterImage;
import dev.ftb.mods.ftbquests.quest.Movable;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.QuestLink;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

/** Creating and editing special canvas elements; transforming and multi-copying selections. */
public final class CanvasEdit {

    private record ClipEntry(long id, double dx, double dy) {
    }

    private static List<ClipEntry> clipboard = List.of();
    private static List<Long> cutClipboard = List.of();
    /**
     * What the last copy or cut of several objects put on the system clipboard. Pasting asks for exactly this text,
     * so whatever was copied or cut last, here or in another program, is what Ctrl+V pastes.
     */
    private static String clipboardMark = "";
    private static final int[] CUT_CLOSE_BOX = new int[4];

    public static void clear() {
        clipboard = List.of();
        cutClipboard = List.of();
        CUT_CLOSE_BOX[2] = 0;
    }

    private CanvasEdit() {
    }

    /** Puts a text on the system clipboard that no earlier copy or cut used. */
    private static void markClipboard(String kind) {
        clipboardMark = "<quest-clusters-" + kind + " " + UUID.randomUUID() + ">";
        Minecraft.getInstance().keyboardHandler.setClipboard(clipboardMark);
    }

    private static boolean clipboardIsOurs() {
        return !clipboardMark.isEmpty() && clipboardMark.equals(Minecraft.getInstance().keyboardHandler.getClipboard());
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("quest_clusters_editor." + key, args);
    }

    // ------------------------------------------------------------------ creation

    private static void create(Chapter chapter, double x, double y, double w, double h, String image, String payload) {
        CompoundTag t = new CompoundTag();
        t.putDouble("x", x);
        t.putDouble("y", y);
        t.putDouble("width", w);
        t.putDouble("height", h);
        t.putString("image", image);
        Ftbq.createImage(Ftbq.newImage(chapter, t, payload), true);
    }

    public static void addGuidePoint(Chapter chapter, double x, double y) {
        create(chapter, x, y, 0.4, 0.4, "", new CanvasElement.Anchor(UUID.randomUUID().toString()).encode());
    }

    public static void addText(QuestScreen screen, Chapter chapter, double x, double y) {
        openTextEditor(screen, new CanvasElement.Text("", CanvasElement.DEFAULT_FONT, 1.0), t -> createText(screen, chapter, x, y, t));
    }

    /** Sized to fit the text at the current zoom, like a typed label. */
    public static void createText(QuestScreen screen, Chapter chapter, double x, double y, CanvasElement.Text t) {
        var font = Minecraft.getInstance().font;
        Component c = Component.literal(t.text()).withStyle(Style.EMPTY.withFont(Rl.parse(t.font())));
        double bs = Math.max(1, screen.getQuestButtonSize());
        create(chapter, x, y, Math.max(0.25, (font.width(c) + 2) / bs), Math.max(0.25, (font.lineHeight + 2) / bs), "", t.encode());
    }

    public static void editText(QuestScreen screen, ChapterImage img, CanvasElement.Text current) {
        openTextEditor(screen, current, t -> setPayload(img, t.encode()));
    }

    public static void addGif(Chapter chapter, double x, double y, ResourceLocation gif) {
        float aspect = GifTextures.aspect(gif);
        create(chapter, x, y, 4.0, Math.max(0.25, 4.0 / aspect), "", new CanvasElement.Gif(gif.toString()).encode());
    }

    public static void addVideo(Chapter chapter, double x, double y, String path) {
        create(chapter, x, y, 4.0, 2.25, "#212121", new CanvasElement.Video(path).encode());
    }

    public static void setPayload(ChapterImage img, String payload) {
        Ftbq.setElement(img, payload);
    }

    private static void openTextEditor(QuestScreen screen, CanvasElement.Text start, java.util.function.Consumer<CanvasElement.Text> done) {
        String[] text = {start.text()};
        String[] font = {start.font()};
        double[] scale = {start.scale()};
        ConfigGroup group = new ConfigGroup("quest_clusters_editor.canvas_text", accepted -> {
            EditorActions.reopen(screen);
            if (accepted && !text[0].isBlank()) {
                done.accept(new CanvasElement.Text(text[0], font[0], scale[0]));
            }
        });
        group.addString("text", text[0], v -> text[0] = v, "");
        List<String> fonts = fonts();
        if (!fonts.contains(font[0])) fonts.add(font[0]);
        group.addEnum("font", font[0], v -> font[0] = v, NameMap.of(CanvasElement.DEFAULT_FONT, fonts).create(), CanvasElement.DEFAULT_FONT);
        group.addDouble("scale", scale[0], v -> scale[0] = v, 1.0, 0.05, 10.0);
        new EditConfigScreen(group).openGui();
    }

    /** Every font in the loaded resource packs (except font/include/), plus the default. */
    public static List<String> fonts() {
        TreeSet<String> out = new TreeSet<>();
        out.add(CanvasElement.DEFAULT_FONT);
        Minecraft.getInstance().getResourceManager().listResources("font", rl -> rl.getPath().endsWith(".json")).keySet()
                .forEach(rl -> {
                    String p = rl.getPath();
                    if (!p.startsWith("font/include/")) {
                        out.add(rl.getNamespace() + ":" + p.substring(5, p.length() - 5));
                    }
                });
        return new ArrayList<>(out);
    }

    // ------------------------------------------------------------------ transform

    public static final int ROTATE_CW = 0, ROTATE_CCW = 1, MIRROR_H = 2, MIRROR_V = 3;

    /** Rotates or mirrors the selected objects' positions around their bounding box centre. */
    public static boolean transform(QuestScreen screen, int mode) {
        QuestScreenAccessor acc = (QuestScreenAccessor) screen;
        Chapter chapter = acc.quest_clusters$getSelectedChapter();
        List<Movable> sel = new ArrayList<>(new LinkedHashSet<>(acc.quest_clusters$getSelectedObjects()));
        sel.removeIf(m -> m == null || m.getChapter() != chapter);
        if (!ClientQuestFile.INSTANCE.canEdit()) return false;
        if (sel.size() < 2) {
            toast("transform.too_few");
            return true;
        }
        if (sel.stream().anyMatch(m -> !(m instanceof Quest || m instanceof QuestLink || m instanceof ChapterImage))) {
            toast("transform.unsupported");
            return true;
        }
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (Movable m : sel) {
            minX = Math.min(minX, m.getX() - m.getWidth() / 2);
            maxX = Math.max(maxX, m.getX() + m.getWidth() / 2);
            minY = Math.min(minY, m.getY() - m.getHeight() / 2);
            maxY = Math.max(maxY, m.getY() + m.getHeight() / 2);
        }
        double cx = (minX + maxX) / 2, cy = (minY + maxY) / 2;
        Map<Long, double[]> positions = new LinkedHashMap<>();
        for (Movable m : sel) positions.put(m.getMovableID(), transformed(mode, cx, cy, m.getX(), m.getY()));
        EditorActions.move(chapter, positions);
        return true;
    }

    static double[] transformed(int mode, double cx, double cy, double x, double y) {
        return switch (mode) {
            case ROTATE_CW -> new double[]{cx - (y - cy), cy + (x - cx)};
            case ROTATE_CCW -> new double[]{cx + (y - cy), cy - (x - cx)};
            case MIRROR_H -> new double[]{2 * cx - x, y};
            default -> new double[]{x, 2 * cy - y};
        };
    }

    // ------------------------------------------------------------------ multi copy / paste

    /** @return true if handled (2+ quests/images selected) */
    public static boolean copy(QuestScreen screen) {
        List<Movable> sel = ((QuestScreenAccessor) screen).quest_clusters$getSelectedObjects();
        if (sel.size() < 2) return false;
        if (sel.stream().anyMatch(m -> !(m instanceof Quest || m instanceof ChapterImage))) {
            toast("copy.unsupported");
            return true;
        }
        double minX = sel.stream().mapToDouble(Movable::getX).min().orElse(0);
        double minY = sel.stream().mapToDouble(Movable::getY).min().orElse(0);
        List<ClipEntry> out = new ArrayList<>();
        for (Movable m : sel) out.add(new ClipEntry(m.getMovableID(), m.getX() - minX, m.getY() - minY));
        clipboard = List.copyOf(out);
        cutClipboard = List.of();
        markClipboard("copy");
        SimpleToast.info(tr("copy.done", out.size()), Component.empty());
        return true;
    }

    public static boolean hasMultiClipboard() {
        return clipboard.size() > 1 && clipboardIsOurs();
    }

    public static int clipboardSize() {
        return clipboard.size();
    }

    /** @return true if handled */
    public static boolean paste(Chapter target, double x, double y, boolean withDeps) {
        if (!hasMultiClipboard() || target == null) return false;
        ListTag objects = new ListTag();
        for (ClipEntry e : clipboard) {
            CompoundTag o = new CompoundTag();
            o.putLong("id", e.id());
            o.putDouble("dx", e.dx());
            o.putDouble("dy", e.dy());
            objects.add(o);
        }
        CompoundTag req = new CompoundTag();
        req.putLong("chapter", target.id);
        req.putDouble("x", x);
        req.putDouble("y", y);
        req.putBoolean("deps", withDeps);
        req.put("objects", objects);
        EditorActions.send(com.questclusters.editor.server.SelectionServer.ACTION_PASTE, req);
        return true;
    }

    /** Copying a quest link copies the quest it points to. Returns true if handled. */
    public static boolean copyLink(QuestLink link) {
        var quest = link.getQuest();
        if (quest.isEmpty()) {
            toast("copy.link_target_missing");
            return true;
        }
        quest.get().copyToClipboard();
        SimpleToast.info(Component.translatable("ftbquests.quest.copied"), Component.literal(quest.get().getTitle().getString()));
        return true;
    }

    // ------------------------------------------------------------------ lossless cross-chapter cut & auto-layout

    /** Cuts the current selection (or hovered quest/image/cluster) preserving original IDs & player progress. */
    public static boolean cut(QuestScreen screen) {
        if (ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()) return false;
        List<Long> ids = collectActionIds(screen, true);
        if (ids.isEmpty()) return false;
        return cutObjects(ids);
    }

    public static boolean cutObjects(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return false;
        List<Long> clean = new ArrayList<>();
        for (long id : ids) {
            if (id != 0L && !clean.contains(id)) clean.add(id);
        }
        if (clean.isEmpty()) return false;
        com.questclusters.editor.client.gui.FloatingPanel.CUT.opened();
        cutClipboard = List.copyOf(clean);
        clipboard = List.of();
        markClipboard("cut");
        SimpleToast.info(tr("cut.done", cutClipboard.size()), tr("cut.hint"));
        return true;
    }

    /** Whether pasting would move a cut selection. Copying anything after the cut, in any program, calls the cut off. */
    public static boolean hasCutClipboard() {
        if (cutClipboard.isEmpty()) return false;
        if (clipboardIsOurs()) return true;
        // no text there: an image was copied, or another program keeps the clipboard locked for a moment
        if (!Minecraft.getInstance().keyboardHandler.getClipboard().isEmpty()) {
            cutClipboard = List.of();
        }
        return false;
    }

    public static int cutSize() {
        return hasCutClipboard() ? cutClipboard.size() : 0;
    }

    public static boolean isCutPending(long movableId) {
        return hasCutClipboard() && cutClipboard.contains(movableId);
    }

    public static void clearCut() {
        if (cutClipboard.isEmpty()) return;
        cutClipboard = List.of();
        if (clipboardIsOurs()) {
            Minecraft.getInstance().keyboardHandler.setClipboard("");
        }
    }

    /** Losslessly moves all pending-cut objects (and full clusters / attached anchors) into {@code target} at (x, y). */
    public static boolean pasteCut(QuestScreen screen, Chapter target, double x, double y, boolean createLinks) {
        if (!hasCutClipboard() || target == null) return false;
        CompoundTag req = new CompoundTag();
        req.putLong("target_chapter", target.id);
        req.putLongArray("ids", cutClipboard);
        req.putDouble("anchor_x", x);
        req.putDouble("anchor_y", y);
        req.putBoolean("anchor_is_center", false);
        req.putInt("auto_layout", -1);
        req.putBoolean("create_links", createLinks);
        req.putBoolean("include_anchors", true);
        req.putBoolean("notify", true);
        EditorActions.send(com.questclusters.editor.server.ChapterRefactor.ACTION_CUT_MOVE, req);
        clearCut();
        if (screen != null) {
            ((QuestScreenAccessor) screen).quest_clusters$getSelectedObjects().clear();
        }
        return true;
    }

    /** Direct lossless migration of {@code ids} into an existing {@code target} chapter. */
    public static void moveToChapter(QuestScreen screen, List<Long> ids, Chapter target, boolean createLinks, int autoLayout) {
        if (ids == null || ids.isEmpty() || target == null) return;
        double maxX = -Double.MAX_VALUE, sumY = 0D;
        int n = 0;
        for (Quest q : target.getQuests()) {
            maxX = Math.max(maxX, q.getX() + q.getWidth());
            sumY += q.getY();
            n++;
        }
        double ax = target.getQuests().isEmpty() ? 0D : (Double.isFinite(maxX) ? maxX + 5.0D : 0D);
        double ay = n > 0 ? Math.round((sumY / n) * 4D) / 4D : 0D;

        CompoundTag req = new CompoundTag();
        req.putLong("target_chapter", target.id);
        req.putLongArray("ids", ids);
        req.putDouble("anchor_x", ax);
        req.putDouble("anchor_y", ay);
        req.putBoolean("anchor_is_center", true);
        req.putInt("auto_layout", autoLayout);
        req.putBoolean("create_links", createLinks);
        req.putBoolean("include_anchors", true);
        req.putBoolean("notify", true);
        EditorActions.send(com.questclusters.editor.server.ChapterRefactor.ACTION_CUT_MOVE, req);
        clearCut();
        if (screen != null) {
            ((QuestScreenAccessor) screen).quest_clusters$getSelectedObjects().clear();
            screen.open(target, false);
        }
    }

    /** Opens a dialog to create a brand-new chapter and losslessly move {@code ids} into it. */
    public static void promptMoveToNewChapter(QuestScreen screen, List<Long> ids, long defaultGroupId, String defaultIconId) {
        if (ids == null || ids.isEmpty()) return;
        String[] title = {""};
        boolean[] autoLayout = {true};
        boolean[] createLinks = {true};
        ConfigGroup group = new ConfigGroup("quest_clusters_editor.new_chapter_move", accepted -> {
            EditorActions.reopen(screen);
            if (accepted && !title[0].isBlank()) {
                CompoundTag req = new CompoundTag();
                req.putString("new_chapter_title", title[0].strip());
                req.putLong("new_chapter_group", defaultGroupId);
                if (defaultIconId != null && !defaultIconId.isBlank()) {
                    req.putString("new_chapter_icon", defaultIconId);
                }
                req.putLongArray("ids", ids);
                req.putDouble("anchor_x", 0D);
                req.putDouble("anchor_y", 0D);
                req.putBoolean("anchor_is_center", true);
                req.putInt("auto_layout", autoLayout[0]
                        ? com.questclusters.editor.data.QuestAutoLayout.HORIZONTAL_LR : -1);
                req.putBoolean("create_links", createLinks[0]);
                req.putBoolean("include_anchors", true);
                req.putBoolean("notify", true);
                EditorActions.send(com.questclusters.editor.server.ChapterRefactor.ACTION_CUT_MOVE, req);
                clearCut();
                ((QuestScreenAccessor) screen).quest_clusters$getSelectedObjects().clear();
            }
        });
        group.addString("title", title[0], v -> title[0] = v, "");
        group.addBool("auto_layout", autoLayout[0], v -> autoLayout[0] = v, true);
        group.addBool("create_links", createLinks[0], v -> createLinks[0] = v, true);
        new EditConfigScreen(group).openGui();
    }

    /** Topological auto-layout of selected quests/links in the current chapter as one undoable step. */
    public static boolean autoLayoutSelection(QuestScreen screen, int direction) {
        if (ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()) return false;
        Chapter ch = ((QuestScreenAccessor) screen).quest_clusters$getSelectedChapter();
        if (ch == null) return false;
        List<Long> ids = new ArrayList<>();
        for (Movable m : ((QuestScreenAccessor) screen).quest_clusters$getSelectedObjects()) {
            if (m != null && m.getChapter() == ch && (m instanceof Quest || m instanceof QuestLink)) {
                if (!ids.contains(m.getMovableID())) ids.add(m.getMovableID());
            }
        }
        if (ids.size() < 2) {
            toast("transform.too_few");
            return true;
        }
        CompoundTag req = new CompoundTag();
        req.putLong("target_chapter", ch.id);
        req.putLongArray("ids", ids);
        req.putBoolean("keep_current_center", true);
        req.putInt("auto_layout", direction);
        req.putBoolean("create_links", false);
        req.putBoolean("include_anchors", false);
        EditorActions.send(com.questclusters.editor.server.ChapterRefactor.ACTION_CUT_MOVE, req);
        return true;
    }

    public static List<Long> collectActionIds(QuestScreen screen, boolean allowHoveredFallback) {
        List<Long> ids = new ArrayList<>();
        for (Movable m : ((QuestScreenAccessor) screen).quest_clusters$getSelectedObjects()) {
            if (m instanceof Quest || m instanceof QuestLink || m instanceof ChapterImage) {
                long id = m.getMovableID();
                if (id != 0L && !ids.contains(id)) ids.add(id);
            }
        }
        if (!ids.isEmpty() || !allowHoveredFallback) return ids;
        for (dev.ftb.mods.ftblibrary.ui.Widget w : screen.questPanel.getWidgets()) {
            if (w instanceof dev.ftb.mods.ftbquests.client.gui.quests.QuestPositionableButton pb
                    && w.shouldDraw() && w.isMouseOver()) {
                long id = pb.moveAndDeleteFocus().getMovableID();
                if (id != 0L) ids.add(id);
                return ids;
            }
            if (w instanceof com.questclusters.client.gui.ClusterBoxWidget cb && w.shouldDraw() && w.isMouseOver()) {
                com.questclusters.client.ClientClusters.store().get(cb.clusterId())
                        .ifPresent(c -> ids.addAll(c.members()));
                return ids;
            }
        }
        return ids;
    }

    public static void renderCutForeground(net.minecraft.client.gui.GuiGraphics g, QuestScreen qs, int mouseX, int mouseY) {
        CUT_CLOSE_BOX[2] = 0;
        if (!hasCutClipboard() || ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()
                || qs.isViewingQuest() || qs.anyModalPanelOpen()) {
            return;
        }

        // 1. Highlight pending-cut widgets on the active canvas
        var panel = qs.questPanel;
        int px0 = com.questclusters.editor.client.gui.CanvasCoords.panelScreenX(panel);
        int py0 = com.questclusters.editor.client.gui.CanvasCoords.panelScreenY(panel);
        g.pose().pushPose();
        g.pose().translate(0F, 0F, 385F);
        g.enableScissor(px0, py0, px0 + panel.width, py0 + panel.height);
        try {
            for (var w : panel.getWidgets()) {
                if (w instanceof dev.ftb.mods.ftbquests.client.gui.quests.QuestPositionableButton pb
                        && w.shouldDraw() && cutClipboard.contains(pb.moveAndDeleteFocus().getMovableID())) {
                    int wx = px0 - (int) panel.getScrollX() + w.posX;
                    int wy = py0 - (int) panel.getScrollY() + w.posY;
                    g.renderOutline(wx - 2, wy - 2, w.width + 4, w.height + 4, 0xFFFFB830);
                }
            }
        } finally {
            g.disableScissor();
        }

        // 2. Bottom-left pending-cut status chip
        var font = Minecraft.getInstance().font;
        int x = Math.max(6, com.questclusters.editor.client.gui.CanvasCoords.chapterPanelRight(qs) + 8);
        int h = 18;
        int yOffset = com.questclusters.editor.client.gui.StyleEyedropper.isActive() ? 38 : 16;
        int y = qs.height - h - yOffset;
        int rightReserve = com.questclusters.editor.client.gui.NavigatorHud.isVisible(qs)
                ? (com.questclusters.editor.client.gui.NavigatorHud.isMinimized() ? 92 : 196) : 28;
        int maxW = Math.max(120, qs.width - x - rightReserve);

        String full = tr("cut.hud", cutClipboard.size()).getString();
        String clipped = font.plainSubstrByWidth(full, Math.max(60, maxW - 30));
        if (clipped.length() < full.length()) clipped += "…";
        int w = font.width(clipped) + 26;

        g.fill(x + 1, y + 2, x + w + 1, y + h + 2, 0x66000000);
        g.fill(x, y, x + w, y + h, 0xEE1A1712);
        g.renderOutline(x, y, w, h, 0xCCFFB830);
        g.drawString(font, clipped, x + 6, y + 5, 0xFFFFE29A, false);

        int cx = x + w - 15, cy = y + 3;
        CUT_CLOSE_BOX[0] = cx;
        CUT_CLOSE_BOX[1] = cy;
        CUT_CLOSE_BOX[2] = 12;
        CUT_CLOSE_BOX[3] = 12;
        boolean hov = mouseX >= cx && mouseX < cx + 12 && mouseY >= cy && mouseY < cy + 12;
        if (hov) g.fill(cx, cy, cx + 12, cy + 12, 0x55FF4D4D);
        g.drawCenteredString(font, "×", cx + 6, cy + 2, hov ? 0xFFFFFFFF : 0xFFB8A88A);
        g.pose().popPose();
    }

    public static boolean mousePressedCutHud(QuestScreen qs, dev.ftb.mods.ftblibrary.ui.input.MouseButton button) {
        if (!hasCutClipboard() || CUT_CLOSE_BOX[2] <= 0 || !button.isLeft()) return false;
        int mx = qs.getMouseX(), my = qs.getMouseY();
        if (mx >= CUT_CLOSE_BOX[0] && mx < CUT_CLOSE_BOX[0] + CUT_CLOSE_BOX[2]
                && my >= CUT_CLOSE_BOX[1] && my < CUT_CLOSE_BOX[1] + CUT_CLOSE_BOX[3]) {
            clearCut();
            return true;
        }
        return false;
    }

    public static boolean keyPressedCut(QuestScreen qs, dev.ftb.mods.ftblibrary.ui.input.Key key) {
        if (ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()
                || !EditorKeys.onCanvas(qs)) {
            return false;
        }
        if (key.is(org.lwjgl.glfw.GLFW.GLFW_KEY_X)
                && net.minecraft.client.gui.screens.Screen.hasControlDown()
                && !net.minecraft.client.gui.screens.Screen.hasShiftDown()
                && !net.minecraft.client.gui.screens.Screen.hasAltDown()) {
            return cut(qs);
        }
        if (key.is(org.lwjgl.glfw.GLFW.GLFW_KEY_V)
                && net.minecraft.client.gui.screens.Screen.hasControlDown()
                && !net.minecraft.client.gui.screens.Screen.hasShiftDown()
                && !net.minecraft.client.gui.screens.Screen.hasAltDown()
                && hasCutClipboard()) {
            Chapter ch = ((QuestScreenAccessor) qs).quest_clusters$getSelectedChapter();
            var xy = ((QuestScreenAccessor) qs).quest_clusters$invokeGetSnappedXY();
            return pasteCut(qs, ch, xy.getFirst(), xy.getSecond(), true);
        }
        if (key.is(org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) && hasCutClipboard()) {
            clearCut();
            return true;
        }
        return false;
    }

    private static void toast(String key) {
        SimpleToast.error(tr(key), Component.empty());
    }
}
