package com.questclusters.editor.client.gui;

import com.questclusters.client.ClientClusters;
import com.questclusters.client.gui.ClusterBoxWidget;
import com.questclusters.client.gui.ClusterFrameWidget;
import com.questclusters.data.ClusterStyle;
import com.questclusters.data.QuestCluster;
import com.questclusters.editor.client.ClientEditor;
import com.questclusters.editor.client.EditorActions;
import com.questclusters.editor.data.NodeKeys;
import com.questclusters.editor.data.QuestExtras;
import com.questclusters.mixin.client.QuestScreenAccessor;
import com.questclusters.net.ClusterPayloads;
import com.questclusters.platform.Ftbq;
import com.questclusters.platform.Net;
import dev.ftb.mods.ftblibrary.ui.Widget;
import dev.ftb.mods.ftblibrary.ui.input.Key;
import dev.ftb.mods.ftblibrary.ui.input.MouseButton;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestButton;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestPanel;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.Movable;
import dev.ftb.mods.ftbquests.quest.Quest;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Adobe-style Eyedropper & Style Painter ({@code I}): sample the visual appearance of any Quest or Quest Cluster and
 * paint it onto other Quests or Clusters with a single click, leaving titles, tasks, rewards, and members untouched.
 */
public final class StyleEyedropper {
    private static final List<String> QUEST_STYLE_KEYS = List.of(
            "shape", "size", "icon_scale", "min_width", "hide_dependency_lines");

    public record QuestSwatch(String sourceName, CompoundTag visualNbt, QuestExtras extras, String linePreset) {
    }

    public record ClusterSwatch(String sourceName, int color, ClusterStyle style) {
    }

    private static boolean active;
    private static QuestSwatch questSwatch;
    private static ClusterSwatch clusterSwatch;
    private static final int[] CLOSE_BOX = new int[4];

    private StyleEyedropper() {
    }

    public static void clear() {
        active = false;
        questSwatch = null;
        clusterSwatch = null;
        CLOSE_BOX[2] = 0;
    }

    public static boolean isActive() {
        return active;
    }

    public static void setActive(boolean on) {
        active = on;
    }

    public static QuestSwatch questSwatch() {
        return questSwatch;
    }

    public static ClusterSwatch clusterSwatch() {
        return clusterSwatch;
    }

    /** Samples visual properties of {@code quest} and arms the painter. */
    public static void sampleQuest(Quest quest) {
        if (quest == null) return;
        CompoundTag full = new CompoundTag();
        Ftbq.write(quest, full);
        CompoundTag visual = new CompoundTag();
        for (String k : QUEST_STYLE_KEYS) {
            if (full.contains(k)) {
                Tag v = full.get(k);
                if (v != null) visual.put(k, v.copy());
            }
        }
        QuestExtras extras = ClientEditor.book().quest(quest.id);
        String preset = quest.getChapter() == null ? null
                : ClientEditor.book().chapter(quest.getChapter().id).nodeLinePresets.get(NodeKeys.quest(quest.id));
        String title = quest.getTitle().getString();
        if (title.isBlank()) title = NodeKeys.hex(quest.id);
        questSwatch = new QuestSwatch(title, visual, extras, preset);
        clusterSwatch = null;
        playSampleSound();
    }

    /** Samples visual properties of {@code cluster} and arms the painter. */
    public static void sampleCluster(QuestCluster cluster) {
        if (cluster == null) return;
        String title = cluster.title().isBlank() ? QuestCluster.idToString(cluster.id()) : cluster.title();
        clusterSwatch = new ClusterSwatch(title, cluster.color(), cluster.style());
        questSwatch = null;
        playSampleSound();
    }

    /** Applies the held {@link QuestSwatch} to {@code targets}. Returns how many quests were updated. */
    public static int applyQuestSwatch(List<Quest> targets) {
        if (questSwatch == null || targets == null || targets.isEmpty()
                || ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()) {
            return 0;
        }
        List<Long> ids = new ArrayList<>(targets.size());
        Long chapterId = null;
        for (Quest q : targets) {
            if (q == null) continue;
            ids.add(q.id);
            if (chapterId == null && q.getChapter() != null) chapterId = q.getChapter().id;
            CompoundTag t = new CompoundTag();
            Ftbq.write(q, t);
            for (String k : QUEST_STYLE_KEYS) {
                if (questSwatch.visualNbt().contains(k)) {
                    Tag v = questSwatch.visualNbt().get(k);
                    if (v != null) t.put(k, v.copy());
                } else {
                    t.remove(k);
                }
            }
            Ftbq.read(q, t);
            q.clearCachedData();
            Ftbq.sendEdit(q);
        }
        if (ids.isEmpty()) return 0;
        QuestExtras ex = questSwatch.extras();
        EditorActions.editQuests("eyedropper_style", ids, old -> ex);
        if (chapterId != null) {
            String preset = questSwatch.linePreset();
            long cid = chapterId;
            boolean needsChapterPatch = false;
            var ce = ClientEditor.book().chapter(cid);
            for (long qid : ids) {
                if (!Objects.equals(ce.nodeLinePresets.get(NodeKeys.quest(qid)), preset)) {
                    needsChapterPatch = true;
                    break;
                }
            }
            if (needsChapterPatch) {
                EditorActions.editChapter("line_preset", cid, c -> {
                    for (long qid : ids) {
                        String key = NodeKeys.quest(qid);
                        if (preset == null || preset.isEmpty()) c.nodeLinePresets.remove(key);
                        else c.nodeLinePresets.put(key, preset);
                    }
                });
            }
        }
        playPaintSound();
        return ids.size();
    }

    /** Applies the held {@link ClusterSwatch} to {@code target}. Holding Shift also copies the title icon. */
    public static boolean applyClusterSwatch(QuestCluster target, boolean includeIcon) {
        if (clusterSwatch == null || target == null
                || ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()) {
            return false;
        }
        ClusterStyle src = clusterSwatch.style();
        ClusterStyle cur = target.style();
        ClusterStyle merged = new ClusterStyle(
                src.titleColor(), src.subtitleColor(), src.borderColor(), src.frameColor(),
                src.background(), src.backgroundMode(), src.sliceBorder(), src.backgroundOnFrame(),
                cur.freeBox(), includeIcon ? src.icon() : cur.icon());
        QuestCluster updated = target.withColor(clusterSwatch.color()).withStyle(merged);
        if (!updated.equals(target)) {
            Net.sendToServer(new ClusterPayloads.Update(updated));
        }
        playPaintSound();
        return true;
    }

    /** Keyboard handler: {@code I} samples hovered quest/cluster or toggles Eyedropper mode; {@code Esc} exits it. */
    public static boolean keyPressed(QuestScreen qs, Key key) {
        if (ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()
                || qs.isViewingQuest() || qs.anyModalPanelOpen()) {
            return false;
        }
        if (active && key.is(GLFW.GLFW_KEY_ESCAPE)) {
            active = false;
            return true;
        }
        if (key.is(GLFW.GLFW_KEY_I) && !Screen.hasControlDown() && !Screen.hasAltDown() && !Screen.hasShiftDown()
                && !isAnyTextInputFocused(qs)) {
            Quest hoveredQuest = hoveredQuest(qs.questPanel);
            QuestCluster hoveredCluster = hoveredQuest == null ? hoveredCluster(qs.questPanel) : null;
            if (hoveredQuest != null) {
                sampleQuest(hoveredQuest);
                active = true;
                return true;
            }
            if (hoveredCluster != null) {
                sampleCluster(hoveredCluster);
                active = true;
                return true;
            }
            active = !active;
            if (active) playSampleSound();
            return true;
        }
        return false;
    }

    /** Intercepts canvas clicks while Eyedropper mode is armed. */
    public static boolean mousePressed(QuestScreen qs, MouseButton button) {
        if (!active || ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()
                || qs.isViewingQuest() || qs.anyModalPanelOpen()) {
            return false;
        }
        int mx = qs.getMouseX(), my = qs.getMouseY();
        if (button.isLeft() && CLOSE_BOX[2] > 0
                && mx >= CLOSE_BOX[0] && mx < CLOSE_BOX[0] + CLOSE_BOX[2]
                && my >= CLOSE_BOX[1] && my < CLOSE_BOX[1] + CLOSE_BOX[3]) {
            active = false;
            return true;
        }
        // Let clicks on sidebars / top buttons / Layers / Navigator pass through first
        if (mx < CanvasCoords.chapterPanelRight(qs) || LayersPanel.isMouseInside(qs, mx, my)
                || NavigatorHud.isMouseInside(qs, mx, my)) {
            return false;
        }
        if (button.isRight()) {
            active = false;
            return true;
        }
        if (!button.isLeft()) {
            return false;
        }

        boolean sampleMode = Screen.hasAltDown() || (questSwatch == null && clusterSwatch == null);
        Quest hq = hoveredQuest(qs.questPanel);
        if (hq != null) {
            if (sampleMode || clusterSwatch != null) {
                sampleQuest(hq);
            } else {
                Chapter ch = ((QuestScreenAccessor) qs).quest_clusters$getSelectedChapter();
                List<Movable> sel = SmartGuidesHud.selectedInChapter(qs, ch);
                List<Quest> selectedQuests = sel.stream().filter(m -> m instanceof Quest).map(m -> (Quest) m).toList();
                if (selectedQuests.size() >= 2 && selectedQuests.contains(hq)) {
                    applyQuestSwatch(selectedQuests);
                } else {
                    applyQuestSwatch(List.of(hq));
                }
            }
            return true;
        }

        QuestCluster hc = hoveredCluster(qs.questPanel);
        if (hc != null) {
            if (sampleMode || questSwatch != null) {
                sampleCluster(hc);
            } else {
                applyClusterSwatch(hc, Screen.hasShiftDown());
            }
            return true;
        }
        return false;
    }

    /** Draws target hover outline + bottom-left Adobe swatch HUD pill when Eyedropper mode is active. */
    public static void renderForeground(GuiGraphics g, QuestScreen qs, int mouseX, int mouseY) {
        CLOSE_BOX[2] = 0;
        if (!active || ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()
                || qs.isViewingQuest() || qs.anyModalPanelOpen()) {
            return;
        }

        g.pose().pushPose();
        g.pose().translate(0F, 0F, 390F);

        // Highlight hovered target on canvas
        Widget hw = hoveredTargetWidget(qs.questPanel);
        if (hw != null) {
            int wx = CanvasCoords.panelScreenX(qs.questPanel) - (int) qs.questPanel.getScrollX() + hw.posX;
            int wy = CanvasCoords.panelScreenY(qs.questPanel) - (int) qs.questPanel.getScrollY() + hw.posY;
            int accent = Screen.hasAltDown() || (questSwatch == null && clusterSwatch == null) ? 0xFF00E5FF : 0xFFFFD86B;
            g.renderOutline(wx - 2, wy - 2, hw.width + 4, hw.height + 4, accent);
            g.renderOutline(wx - 3, wy - 3, hw.width + 6, hw.height + 6, (accent & 0x00FFFFFF) | 0x66000000);
        }

        // Bottom-left swatch HUD chip
        Font font = Minecraft.getInstance().font;
        Component label;
        int swatchColor;
        if (questSwatch != null) {
            label = Component.translatable("quest_clusters_editor.eyedropper.hud_quest", questSwatch.sourceName());
            swatchColor = 0xFF2680EB;
        } else if (clusterSwatch != null) {
            label = Component.translatable("quest_clusters_editor.eyedropper.hud_cluster", clusterSwatch.sourceName());
            swatchColor = clusterSwatch.color() | 0xFF000000;
        } else {
            label = Component.translatable("quest_clusters_editor.eyedropper.hud_empty");
            swatchColor = 0xFF00E5FF;
        }

        int x = Math.max(6, CanvasCoords.chapterPanelRight(qs) + 8);
        int h = 18;
        int y = qs.height - h - 16;
        int rightReserve = NavigatorHud.isVisible(qs) ? (NavigatorHud.isMinimized() ? 92 : 196) : 28;
        int maxW = Math.max(120, qs.width - x - rightReserve);
        String full = label.getString();
        String clipped = font.plainSubstrByWidth(full, Math.max(60, maxW - 44));
        if (clipped.length() < full.length()) clipped = clipped + "…";
        int textW = font.width(clipped);
        int w = 22 + textW + 20;

        g.fill(x + 1, y + 2, x + w + 1, y + h + 2, 0x66000000);
        g.fill(x, y, x + w, y + h, 0xEC16181F);
        g.renderOutline(x, y, w, h, 0x8800E5FF);

        // Swatch colour square
        g.fill(x + 5, y + 4, x + 15, y + 14, swatchColor);
        g.renderOutline(x + 5, y + 4, 10, 10, 0xCCFFFFFF);

        g.drawString(font, clipped, x + 19, y + 5, 0xFFE8F0FA, false);

        // Close [x] button
        int cx = x + w - 15, cy = y + 3;
        CLOSE_BOX[0] = cx;
        CLOSE_BOX[1] = cy;
        CLOSE_BOX[2] = 12;
        CLOSE_BOX[3] = 12;
        boolean hoverClose = mouseX >= cx && mouseX < cx + 12 && mouseY >= cy && mouseY < cy + 12;
        if (hoverClose) g.fill(cx, cy, cx + 12, cy + 12, 0x55FF4D4D);
        g.drawCenteredString(font, "×", cx + 6, cy + 2, hoverClose ? 0xFFFFFFFF : 0xFF9AA4B2);

        g.pose().popPose();
    }

    private static boolean isAnyTextInputFocused(QuestScreen qs) {
        var cp = ((QuestScreenAccessor) qs).quest_clusters$getChapterPanel();
        return LayersPanel.isSearchFocused()
                || (cp != null && com.questclusters.client.gui.ChapterSearchWidgets.isSearchFocused(cp));
    }

    private static Quest hoveredQuest(QuestPanel panel) {
        for (Widget w : panel.getWidgets()) {
            if (w instanceof QuestButton qb && !(w instanceof dev.ftb.mods.ftbquests.client.gui.quests.QuestLinkButton)
                    && w.shouldDraw() && w.isMouseOver() && qb.moveAndDeleteFocus() instanceof Quest q) {
                return q;
            }
        }
        return null;
    }

    private static QuestCluster hoveredCluster(QuestPanel panel) {
        List<Widget> widgets = panel.getWidgets();
        for (int i = widgets.size() - 1; i >= 0; i--) {
            Widget w = widgets.get(i);
            if (!w.shouldDraw() || !w.isMouseOver()) continue;
            if (w instanceof ClusterBoxWidget box) {
                return ClientClusters.store().get(box.clusterId()).orElse(null);
            }
            if (w instanceof ClusterFrameWidget frame) {
                return ClientClusters.store().get(frame.clusterId()).orElse(null);
            }
        }
        return null;
    }

    private static Widget hoveredTargetWidget(QuestPanel panel) {
        for (Widget w : panel.getWidgets()) {
            if (w instanceof QuestButton && !(w instanceof dev.ftb.mods.ftbquests.client.gui.quests.QuestLinkButton)
                    && w.shouldDraw() && w.isMouseOver()) {
                return w;
            }
        }
        List<Widget> widgets = panel.getWidgets();
        for (int i = widgets.size() - 1; i >= 0; i--) {
            Widget w = widgets.get(i);
            if ((w instanceof ClusterBoxWidget || w instanceof ClusterFrameWidget) && w.shouldDraw() && w.isMouseOver()) {
                return w;
            }
        }
        return null;
    }

    private static void playSampleSound() {
        var mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.35F));
        }
    }

    private static void playPaintSound() {
        var mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 1.25F, 0.5F));
        }
    }
}
