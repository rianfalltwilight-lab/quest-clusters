package com.questclusters.editor.client.gui;

import com.questclusters.mixin.client.QuestPanelAccessor;
import com.questclusters.mixin.client.QuestScreenAccessor;
import dev.ftb.mods.ftbquests.client.gui.quests.ChapterPanel;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestPanel;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;

/** Exact conversion between quest-canvas coordinates and screen pixels for {@link QuestPanel}. */
public final class CanvasCoords {
    private CanvasCoords() {
    }

    /** Right edge of the left chapter sidebar when expanded, or 20 px for the collapsed toggle tab. */
    public static int chapterPanelRight(QuestScreen qs) {
        ChapterPanel cp = ((QuestScreenAccessor) qs).quest_clusters$getChapterPanel();
        return cp != null && cp.shouldDraw() ? cp.posX + cp.width : 20;
    }

    public static double cell(QuestPanel panel) {
        QuestScreen qs = ((QuestPanelAccessor) panel).quest_clusters$getQuestScreen();
        return Math.max(1D, qs.getQuestButtonSize() + qs.getQuestButtonSpacing());
    }

    public static int panelScreenX(QuestPanel panel) {
        return panel.getGui().getX() + panel.posX;
    }

    public static int panelScreenY(QuestPanel panel) {
        return panel.getGui().getY() + panel.posY;
    }

    public static int toScreenX(QuestPanel panel, double canvasX) {
        QuestPanelAccessor acc = (QuestPanelAccessor) panel;
        double c = cell(panel);
        int scroll = (int) panel.getScrollX();
        return panelScreenX(panel) - scroll + (int) Math.round((canvasX - acc.quest_clusters$getQuestMinX()) * c);
    }

    public static int toScreenY(QuestPanel panel, double canvasY) {
        QuestPanelAccessor acc = (QuestPanelAccessor) panel;
        double c = cell(panel);
        int scroll = (int) panel.getScrollY();
        return panelScreenY(panel) - scroll + (int) Math.round((canvasY - acc.quest_clusters$getQuestMinY()) * c);
    }

    public static double toCanvasX(QuestPanel panel, double screenX) {
        QuestPanelAccessor acc = (QuestPanelAccessor) panel;
        double c = cell(panel);
        return acc.quest_clusters$getQuestMinX() + (screenX - panelScreenX(panel) + panel.getScrollX()) / c;
    }

    public static double toCanvasY(QuestPanel panel, double screenY) {
        QuestPanelAccessor acc = (QuestPanelAccessor) panel;
        double c = cell(panel);
        return acc.quest_clusters$getQuestMinY() + (screenY - panelScreenY(panel) + panel.getScrollY()) / c;
    }
}
