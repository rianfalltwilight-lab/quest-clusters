package com.questclusters.editor.client.gui;

import com.questclusters.client.ClientClusters;
import com.questclusters.client.gui.ClusterBoxWidget;
import com.questclusters.client.gui.ClusterWidgets;
import com.questclusters.client.gui.ScreenKeys;
import com.questclusters.data.QuestCluster;
import com.questclusters.editor.client.EditorKeys;
import com.questclusters.editor.data.QuestChainGraph;
import com.questclusters.editor.data.QuestChainGraph.Role;
import com.questclusters.editor.data.QuestChainGraph.Snapshot;
import com.questclusters.mixin.client.QuestButtonAccessor;
import com.questclusters.mixin.client.QuestScreenAccessor;
import com.questclusters.platform.Ftbq;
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
import dev.ftb.mods.ftbquests.quest.QuestLink;
import dev.ftb.mods.ftbquests.quest.QuestObject;
import dev.ftb.mods.ftbquests.quest.TeamData;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Quest Chain Spotlight & Docked Lineage Navigation Sidebar ({@code H} / {@code Alt+Click}):
 * <ul>
 *   <li>Dims unrelated quests, cluster boxes, and dependency lines on the canvas to ~20% opacity while highlighting
 *       the target quest's upstream prerequisites (Done / Actionable Frontier ★ / Pending) and downstream unlocks.</li>
 *   <li>Docks a scrollable lineage navigator on the right side of {@link QuestScreen} (for both players and editors)
 *       with an "Actionable Now" frontier section, topological prerequisite steps, cross-chapter jump tags, 1-hop vs
 *       full-chain toggle, and one-click connection to {@link RouteTrackerHud}.</li>
 * </ul>
 */
public final class QuestChainHud {
    public static final int PANEL_W = 172;
    private static final int ROW_H = 15;
    private static final int PANEL_BG = 0xEE141720;
    private static final int HEADER_BG = 0xF61D212D;
    private static final int CARD_BG = 0xE61B202C;
    private static final int SECTION_BG = 0xE0222736;
    private static final int BORDER = 0x55FFFFFF;

    private static long targetQuestId;
    private static boolean sidebarOpen;
    private static boolean fullChain = true;
    private static boolean actionableOpen = true, upstreamOpen = true, downstreamOpen = true;
    private static int scrollRow;
    private static long lastClickedQuestId;
    private static long lastClickMs;

    private static Snapshot cachedSnapshot;
    private static long cachedTargetId;
    private static boolean cachedFullChain;
    private static long cachedTimeMs;

    private static int px, py, pw, ph;
    private static int pillX, pillY, pillW, pillH;
    private static final int[] HOP_BOX = new int[4];
    private static final int[] TRACK_BOX = new int[4];
    private static final int[] FOLD_BOX = new int[4];
    private static final int[] CLOSE_BOX = new int[4];
    private static final int[] TARGET_CARD_BOX = new int[4];
    private static int listTop, listRowsCapacity;

    private sealed interface Row {
        record Section(int group, String titleKey, int count, int doneCount, int accentArgb, boolean expanded) implements Row {
        }

        record StepRow(Quest quest, Role role, int stepIndex, boolean crossChapter, boolean actionableSection) implements Row {
        }
    }

    private static final List<Row> VISIBLE_ROWS = new ArrayList<>();

    /** Self-test inspection metrics updated every rendered frame. */
    public static int lastHighlightedNodes;
    public static int lastDimmedNodes;
    public static int lastHighlightedEdges;
    public static int lastDimmedEdges;
    public static boolean lastSidebarRendered;

    private QuestChainHud() {
    }

    public static void clear() {
        clearSpotlight();
        RouteTrackerHud.clear();
    }

    public static void clearSpotlight() {
        targetQuestId = 0L;
        sidebarOpen = false;
        scrollRow = 0;
        cachedSnapshot = null;
        cachedTimeMs = 0L;
        VISIBLE_ROWS.clear();
        pw = 0;
        pillW = 0;
        lastSidebarRendered = false;
    }

    public static long targetQuestId() {
        return targetQuestId;
    }

    public static boolean isSpotlightActive() {
        return targetQuestId != 0L && ClientQuestFile.INSTANCE != null;
    }

    public static boolean isSidebarOpen() {
        return isSpotlightActive() && sidebarOpen;
    }

    public static void setSidebarOpen(boolean open) {
        sidebarOpen = open;
        if (open) {
            LayersPanel.setOpen(false);
        }
    }

    public static boolean isFullChain() {
        return fullChain;
    }

    public static void setFullChain(boolean full) {
        if (fullChain != full) {
            fullChain = full;
            scrollRow = 0;
            cachedTimeMs = 0L;
        }
    }

    /** Width the open sidebar takes at the right edge (as drawn last), 0 if it is not there. */
    public static int dockedWidth() {
        return isSidebarOpen() ? pw : 0;
    }

    public static int visibleRowCount() {
        return VISIBLE_ROWS.size();
    }

    public static void focus(long questId) {
        if (questId == 0L || ClientQuestFile.INSTANCE == null || ClientQuestFile.INSTANCE.getQuest(questId) == null) {
            return;
        }
        FloatingPanel.CHAIN.opened();
        targetQuestId = questId;
        sidebarOpen = true;
        scrollRow = 0;
        cachedTimeMs = 0L;
        LayersPanel.setOpen(false);
    }

    public static void toggleFor(long questId) {
        if (questId == 0L) return;
        if (targetQuestId == questId) {
            clearSpotlight();
        } else {
            focus(questId);
        }
    }

    /** Resets per-frame canvas counters at the beginning of {@code QuestPanel.draw}. */
    public static void beginCanvasFrame() {
        lastHighlightedNodes = 0;
        lastDimmedNodes = 0;
        lastHighlightedEdges = 0;
        lastDimmedEdges = 0;
    }

    /** The chain shown now; null without one, or if working it out failed (the spotlight is then closed). */
    public static Snapshot currentSnapshot() {
        return FloatingPanel.CHAIN.compute(QuestChainHud::snapshot);
    }

    private static Snapshot snapshot() {
        ClientQuestFile file = ClientQuestFile.INSTANCE;
        if (file == null || targetQuestId == 0L) return null;
        if (file.getQuest(targetQuestId) == null) {
            clearSpotlight();
            return null;
        }
        long now = System.currentTimeMillis();
        if (cachedSnapshot == null || cachedTargetId != targetQuestId || cachedFullChain != fullChain || now - cachedTimeMs > 200L) {
            cachedSnapshot = analyzeFor(file, targetQuestId, fullChain);
            cachedTargetId = targetQuestId;
            cachedFullChain = fullChain;
            cachedTimeMs = now;
        }
        return cachedSnapshot;
    }

    /** Builds a {@link QuestChainGraph.Snapshot} from the live {@link ClientQuestFile}. */
    public static Snapshot analyzeFor(ClientQuestFile file, long questId, boolean full) {
        Map<Long, QuestChainGraph.Node> nodes = new LinkedHashMap<>();
        boolean edit = file.canEdit();
        TeamData td = file.selfTeamData;
        int[] chIndex = {0};
        file.forAllChapters(ch -> {
            int ci = chIndex[0]++;
            boolean chVis = edit || (td != null && ch.isVisible(td));
            for (Quest q : ch.getQuests()) {
                boolean qVis = chVis && (edit || (td != null && q.isVisible(td)));
                List<Long> deps = new ArrayList<>();
                for (QuestObject dep : q.streamDependencies().toList()) {
                    if (dep instanceof Quest dq && dq.isValid()) {
                        deps.add(dq.id);
                    }
                }
                double order = ci * 1_000_000D + q.getY() * 1_000D + q.getX();
                nodes.put(q.id, new QuestChainGraph.Node(q.id, ch.id, deps, td != null && td.isCompleted(q), qVis, order));
            }
        });
        return QuestChainGraph.analyze(nodes, questId, full);
    }

    // ------------------------------------------------------------------ foreground rendering

    public static void renderForeground(GuiGraphics g, QuestScreen qs, int mouseX, int mouseY) {
        pw = 0;
        pillW = 0;
        lastSidebarRendered = false;
        HOP_BOX[2] = TRACK_BOX[2] = FOLD_BOX[2] = CLOSE_BOX[2] = TARGET_CARD_BOX[2] = 0;

        if (!isSpotlightActive() || qs.isViewingQuest() || qs.anyModalPanelOpen()) {
            return;
        }
        Snapshot snap = currentSnapshot();
        if (snap == null) return;

        // 1. Highlight or dim collapsed cluster boxes on the active canvas
        renderCollapsedClusterSpotlight(g, qs, snap);

        Font font = Minecraft.getInstance().font;
        ClientQuestFile file = ClientQuestFile.INSTANCE;
        Quest target = file.getQuest(targetQuestId);
        if (target == null) return;

        g.pose().pushPose();
        g.pose().translate(0F, 0F, 408F);

        // If the sidebar is folded (e.g. while LayersPanel is open or user clicked [▸]), show a sleek top-right chip
        if (!sidebarOpen) {
            String chipText = "⛓ " + font.plainSubstrByWidth(target.getTitle().getString(), 88);
            pillW = font.width(chipText) + 28;
            pillH = 16;
            int rightOffset = LayersPanel.isOpen() ? LayersPanel.PANEL_W + 28 : 24;
            pillX = Math.max(8, qs.width - pillW - rightOffset);
            pillY = 6;

            g.fill(pillX + 1, pillY + 1, pillX + pillW + 1, pillY + pillH + 1, 0x66000000);
            g.fill(pillX, pillY, pillX + pillW, pillY + pillH, HEADER_BG);
            g.renderOutline(pillX, pillY, pillW, pillH, 0xAAFFD86B);

            setBox(FOLD_BOX, pillX, pillY, pillW - 15, pillH);
            boolean hOpen = inside(mouseX, mouseY, FOLD_BOX);
            g.drawString(font, chipText, pillX + 5, pillY + 4, hOpen ? 0xFFFFFFFF : 0xFFFFD86B, false);

            setBox(CLOSE_BOX, pillX + pillW - 14, pillY + 2, 12, 12);
            boolean hClose = inside(mouseX, mouseY, CLOSE_BOX);
            if (hClose) g.fill(CLOSE_BOX[0], CLOSE_BOX[1], CLOSE_BOX[0] + 12, CLOSE_BOX[1] + 12, 0x55FF4D4D);
            g.drawCenteredString(font, "×", CLOSE_BOX[0] + 6, CLOSE_BOX[1] + 2, hClose ? 0xFFFFFFFF : 0xFFB0BAC8);

            g.pose().popPose();
            return;
        }

        // 2. Full docked Quest Chain Lineage Sidebar
        pw = PANEL_W;
        px = qs.width - pw - 22;
        py = 6;
        int bottomReserve = NavigatorHud.reservedBottomHeight(qs);
        ph = Math.max(96, qs.height - py - bottomReserve);

        Chapter activeChapter = ((QuestScreenAccessor) qs).quest_clusters$getSelectedChapter();
        rebuildRows(file, snap, activeChapter);

        // Panel shadow & frame
        g.fill(px + 2, py + 2, px + pw + 2, py + ph + 2, 0x66000000);
        g.fill(px, py, px + pw, py + ph, PANEL_BG);
        g.fill(px, py, px + pw, py + 16, HEADER_BG);
        g.renderOutline(px, py, pw, ph, BORDER);

        // Header buttons (right-to-left): [×] close spotlight, [▸] fold sidebar, [📌] track route, [1跳/全链] depth
        int bx = px + pw - 14;
        setBox(CLOSE_BOX, bx, py + 2, 12, 12);
        drawHeaderBtn(g, font, CLOSE_BOX, "×", false, mouseX, mouseY, 0x55FF4D4D);

        bx -= 13;
        setBox(FOLD_BOX, bx, py + 2, 12, 12);
        drawHeaderBtn(g, font, FOLD_BOX, "▸", false, mouseX, mouseY, 0x33FFFFFF);

        boolean tracking = RouteTrackerHud.isTracking(targetQuestId);
        bx -= 15;
        setBox(TRACK_BOX, bx, py + 2, 14, 12);
        drawHeaderBtn(g, font, TRACK_BOX, "📌", tracking, mouseX, mouseY, 0xCCDF9B1B);

        String hopLabel = Component.translatable(fullChain
                ? "quest_clusters_editor.chain.mode_full"
                : "quest_clusters_editor.chain.mode_hop").getString();
        int hopW = Math.max(24, font.width(hopLabel) + 6);
        bx -= (hopW + 2);
        setBox(HOP_BOX, bx, py + 2, hopW, 12);
        drawHeaderBtn(g, font, HOP_BOX, hopLabel, !fullChain, mouseX, mouseY, 0xAA2680EB);

        String hdrTitle = font.plainSubstrByWidth(
                Component.translatable("quest_clusters_editor.chain.title").getString(),
                Math.max(36, bx - px - 8));
        g.drawString(font, hdrTitle, px + 5, py + 4, 0xFFE6EEF8, false);

        // Target quest summary card
        int cardX = px + 4, cardY = py + 19, cardW = pw - 8, cardH = 28;
        setBox(TARGET_CARD_BOX, cardX, cardY, cardW, cardH);
        boolean hCard = inside(mouseX, mouseY, TARGET_CARD_BOX);
        g.fill(cardX, cardY, cardX + cardW, cardY + cardH, hCard ? 0xF0252C3D : CARD_BG);
        g.renderOutline(cardX, cardY, cardW, cardH, 0x88FFD86B);

        target.getIcon().draw(g, cardX + 4, cardY + 4, 14, 14);
        String tName = font.plainSubstrByWidth(target.getTitle().getString(), cardW - 24);
        g.drawString(font, tName, cardX + 21, cardY + 3, 0xFFFFE699, false);

        TeamData td = file.selfTeamData;
        boolean targetDone = td != null && td.isCompleted(target);
        String subText;
        int subCol;
        if (targetDone) {
            subText = "✔ " + Component.translatable("quest_clusters_editor.chain.status_done").getString();
            subCol = 0xFF3BD671;
        } else if (snap.totalUpstream() == 0) {
            subText = "⚡ " + Component.translatable("quest_clusters_editor.chain.status_ready").getString();
            subCol = 0xFFFFC845;
        } else {
            int rem = snap.totalUpstream() - snap.completedUpstream();
            subText = Component.translatable("quest_clusters_editor.chain.status_progress",
                    snap.completedUpstream(), snap.totalUpstream(), rem).getString();
            subCol = rem == 0 ? 0xFFFFC845 : 0xFF8CD6FF;
        }
        g.drawString(font, font.plainSubstrByWidth(subText, cardW - 24), cardX + 21, cardY + 13, subCol, false);

        // Progress bar along bottom of target card
        int barX = cardX + 3, barY = cardY + cardH - 3, barW = cardW - 6;
        g.fill(barX, barY, barX + barW, barY + 2, 0x33FFFFFF);
        float ratio = targetDone ? 1F : (snap.totalUpstream() == 0 ? 0.15F
                : (float) snap.completedUpstream() / snap.totalUpstream());
        int fillW = Math.round(barW * Mth.clamp(ratio, 0F, 1F));
        if (fillW > 0) {
            g.fill(barX, barY, barX + fillW, barY + 2, targetDone ? 0xFF3BD671 : 0xFF38C8FF);
        }

        // Scrollable lineage rows
        listTop = cardY + cardH + 3;
        int listH = Math.max(ROW_H, py + ph - listTop - 4);
        listRowsCapacity = Math.max(1, listH / ROW_H);
        int maxScroll = Math.max(0, VISIBLE_ROWS.size() - listRowsCapacity);
        scrollRow = Mth.clamp(scrollRow, 0, maxScroll);

        Row hoveredRow = null;
        if (VISIBLE_ROWS.isEmpty()) {
            String empty = font.plainSubstrByWidth(
                    Component.translatable("quest_clusters_editor.chain.empty").getString(), pw - 12);
            g.drawCenteredString(font, empty, px + pw / 2, listTop + 8, 0xFF8A96A8);
        } else {
            int end = Math.min(VISIBLE_ROWS.size(), scrollRow + listRowsCapacity);
            for (int i = scrollRow; i < end; i++) {
                int ry = listTop + (i - scrollRow) * ROW_H;
                int rw = pw - (maxScroll > 0 ? 11 : 8);
                int rx = px + 4;
                boolean hov = mouseX >= rx && mouseX < rx + rw && mouseY >= ry && mouseY < ry + ROW_H;
                Row row = VISIBLE_ROWS.get(i);
                if (hov) hoveredRow = row;
                drawRow(g, font, row, rx, ry, rw, hov, td);
            }
            if (maxScroll > 0) {
                int sbX = px + pw - 6;
                int sbH = listRowsCapacity * ROW_H;
                g.fill(sbX, listTop, sbX + 3, listTop + sbH, 0x26FFFFFF);
                int thumbH = Math.max(10, sbH * listRowsCapacity / VISIBLE_ROWS.size());
                int thumbY = listTop + (sbH - thumbH) * scrollRow / maxScroll;
                g.fill(sbX, thumbY, sbX + 3, thumbY + thumbH, 0x99FFFFFF);
            }
        }

        // Hover tooltip for header pills or cross-chapter step rows
        renderTooltip(g, qs, font, mouseX, mouseY, hoveredRow, tracking);

        g.pose().popPose();
        lastSidebarRendered = true;
    }

    private static void renderCollapsedClusterSpotlight(GuiGraphics g, QuestScreen qs, Snapshot snap) {
        QuestPanel panel = qs.questPanel;
        int pX0 = CanvasCoords.panelScreenX(panel);
        int pY0 = CanvasCoords.panelScreenY(panel);
        int pX1 = pX0 + panel.width;
        int pY1 = pY0 + panel.height;

        ClientQuestFile file = ClientQuestFile.INSTANCE;
        g.pose().pushPose();
        g.pose().translate(0F, 0F, 280F);
        g.enableScissor(pX0, pY0, pX1, pY1);
        try {
            drawClusterSpotlight(g, panel, file, snap, pX0, pY0);
        } finally {
            g.disableScissor();
        }
        g.pose().popPose();
    }

    private static void drawClusterSpotlight(GuiGraphics g, QuestPanel panel, ClientQuestFile file, Snapshot snap, int pX0, int pY0) {
        float pulse = 0.78F + 0.22F * Mth.sin((System.currentTimeMillis() % 1400L) * ((float) Math.PI * 2F / 1400F));
        for (Widget w : panel.getWidgets()) {
            if (!(w instanceof ClusterBoxWidget box) || !box.shouldDraw()) continue;
            QuestCluster cluster = ClientClusters.store().get(box.clusterId()).orElse(null);
            if (cluster == null) continue;

            List<Long> memberQuests = new ArrayList<>();
            for (long mid : cluster.members()) {
                Object obj = Ftbq.lookup(file, mid);
                if (obj instanceof Quest q) memberQuests.add(q.id);
                else if (obj instanceof QuestLink link) link.getQuest().ifPresent(q -> memberQuests.add(q.id));
            }
            Role role = snap.highestRole(memberQuests);
            int wx = pX0 - (int) panel.getScrollX() + box.posX;
            int wy = pY0 - (int) panel.getScrollY() + box.posY;
            if (role == null) {
                g.fill(wx, wy, wx + box.width, wy + box.height, 0x8C0C0E14);
                lastDimmedNodes++;
            } else {
                int alpha = (int) (245 * pulse);
                int col = (alpha << 24) | (role.argb() & 0xFFFFFF);
                g.renderOutline(wx - 2, wy - 2, box.width + 4, box.height + 4, col);
                g.renderOutline(wx - 3, wy - 3, box.width + 6, box.height + 6, (role.argb() & 0x00FFFFFF) | 0x66000000);
                lastHighlightedNodes++;
            }
        }
    }

    private static void rebuildRows(ClientQuestFile file, Snapshot snap, Chapter activeChapter) {
        VISIBLE_ROWS.clear();
        long activeChId = activeChapter != null ? activeChapter.id : 0L;

        // 1. Actionable frontier section ("⚡ Do Now")
        if (!snap.actionableIds().isEmpty()) {
            VISIBLE_ROWS.add(new Row.Section(0, "quest_clusters_editor.chain.sec_actionable",
                    snap.actionableIds().size(), -1, 0xFFFFB830, actionableOpen));
            if (actionableOpen) {
                for (long qid : snap.actionableIds()) {
                    Quest q = file.getQuest(qid);
                    if (q != null) {
                        Role r = qid == snap.targetId() ? Role.TARGET : Role.UPSTREAM_ACTIONABLE;
                        VISIBLE_ROWS.add(new Row.StepRow(q, r, snap.stepOf(qid),
                                q.getChapter() != null && q.getChapter().id != activeChId, true));
                    }
                }
            }
        }

        // 2. Topological upstream prerequisites ("↑ Prerequisites")
        if (!snap.orderedUpstream().isEmpty()) {
            VISIBLE_ROWS.add(new Row.Section(1, "quest_clusters_editor.chain.sec_upstream",
                    snap.totalUpstream(), snap.completedUpstream(), 0xFF38C8FF, upstreamOpen));
            if (upstreamOpen) {
                for (long qid : snap.orderedUpstream()) {
                    Quest q = file.getQuest(qid);
                    if (q != null) {
                        VISIBLE_ROWS.add(new Row.StepRow(q, snap.roleOf(qid), snap.stepOf(qid),
                                q.getChapter() != null && q.getChapter().id != activeChId, false));
                    }
                }
            }
        }

        // 3. Downstream unlocks ("↓ Unlocks")
        if (!snap.orderedDownstream().isEmpty()) {
            VISIBLE_ROWS.add(new Row.Section(2, "quest_clusters_editor.chain.sec_downstream",
                    snap.orderedDownstream().size(), -1, 0xFFC57BFF, downstreamOpen));
            if (downstreamOpen) {
                for (long qid : snap.orderedDownstream()) {
                    Quest q = file.getQuest(qid);
                    if (q != null) {
                        VISIBLE_ROWS.add(new Row.StepRow(q, Role.DOWNSTREAM, 0,
                                q.getChapter() != null && q.getChapter().id != activeChId, false));
                    }
                }
            }
        }
    }

    private static void drawRow(GuiGraphics g, Font font, Row row, int rx, int ry, int rw, boolean hov, TeamData td) {
        if (row instanceof Row.Section sec) {
            g.fill(rx, ry, rx + rw, ry + ROW_H - 1, hov ? 0xEE2B3246 : SECTION_BG);
            g.fill(rx, ry, rx + 2, ry + ROW_H - 1, sec.accentArgb());
            String countStr = sec.doneCount() >= 0
                    ? " (" + sec.doneCount() + "/" + sec.count() + ")"
                    : " (" + sec.count() + ")";
            String label = (sec.expanded() ? "▾ " : "▸ ")
                    + Component.translatable(sec.titleKey()).getString() + countStr;
            g.drawString(font, font.plainSubstrByWidth(label, rw - 8), rx + 5, ry + 3, 0xFFE6EEF8, false);
            return;
        }

        Row.StepRow sr = (Row.StepRow) row;
        if (hov) {
            g.fill(rx, ry, rx + rw, ry + ROW_H - 1, 0x30FFFFFF);
        }
        int accent = sr.role() != null ? sr.role().argb() : 0xFF8894A6;
        g.fill(rx, ry + 1, rx + 2, ry + ROW_H - 2, accent);

        String badge = switch (sr.role()) {
            case TARGET -> "◎";
            case UPSTREAM_ACTIONABLE -> "★";
            case UPSTREAM_DONE -> "✔";
            case DOWNSTREAM -> "↳";
            default -> sr.stepIndex() > 0 ? (sr.stepIndex() + ".") : "•";
        };
        g.drawString(font, badge, rx + 5, ry + 3, accent, false);
        int badgeW = Math.max(10, font.width(badge) + 2);

        int iconX = rx + 5 + badgeW;
        sr.quest().getIcon().draw(g, iconX, ry + 2, 10, 10);

        int rightReserve = sr.crossChapter() ? 14 : 2;
        int textX = iconX + 13;
        int availW = Math.max(24, rx + rw - textX - rightReserve);
        boolean done = td != null && td.isCompleted(sr.quest());
        int textCol = sr.role() == Role.UPSTREAM_ACTIONABLE ? 0xFFFFDF80
                : (done ? 0xFF8BE2A8 : 0xFFDCE6F4);
        String title = font.plainSubstrByWidth(sr.quest().getTitle().getString(), availW);
        g.drawString(font, title, textX, ry + 3, textCol, false);

        if (sr.crossChapter()) {
            g.drawString(font, "↗", rx + rw - 11, ry + 3, 0xFF7AC8FF, false);
        }
    }

    private static void renderTooltip(GuiGraphics g, QuestScreen qs, Font font, int mx, int my,
                                      Row hoveredRow, boolean tracking) {
        List<Component> lines = new ArrayList<>();
        if (inside(mx, my, HOP_BOX)) {
            lines.add(Component.translatable("quest_clusters_editor.chain.tip_hop"));
        } else if (inside(mx, my, TRACK_BOX)) {
            lines.add(Component.translatable(tracking
                    ? "quest_clusters_editor.chain.tip_untrack"
                    : "quest_clusters_editor.chain.tip_track"));
        } else if (inside(mx, my, FOLD_BOX)) {
            lines.add(Component.translatable("quest_clusters_editor.chain.tip_fold"));
        } else if (inside(mx, my, CLOSE_BOX)) {
            lines.add(Component.translatable("quest_clusters_editor.chain.tip_close"));
        } else if (hoveredRow instanceof Row.StepRow sr) {
            lines.add(sr.quest().getTitle());
            if (sr.quest().getChapter() != null) {
                lines.add(Component.translatable("quest_clusters_editor.chain.in_chapter",
                        sr.quest().getChapter().getTitle()));
            }
            lines.add(Component.translatable("quest_clusters_editor.chain.tip_row"));
        }
        if (lines.isEmpty()) return;

        int maxW = 0;
        for (Component c : lines) maxW = Math.max(maxW, font.width(c));
        int tw = maxW + 10;
        int th = lines.size() * 11 + 6;
        int tx = Math.max(4, Math.min(px - tw - 4, mx - tw - 6));
        if (tx < 4) tx = Math.max(4, Math.min(qs.width - tw - 4, mx - tw / 2));
        int ty = Mth.clamp(my - th / 2, 4, Math.max(4, qs.height - th - 4));

        g.fill(tx + 1, ty + 1, tx + tw + 1, ty + th + 1, 0x66000000);
        g.fill(tx, ty, tx + tw, ty + th, 0xF410131B);
        g.renderOutline(tx, ty, tw, th, 0x66FFFFFF);
        for (int i = 0; i < lines.size(); i++) {
            g.drawString(font, lines.get(i), tx + 5, ty + 4 + i * 11, i == 0 ? 0xFFFFFFFF : 0xFFAAB8CC, false);
        }
    }

    private static void drawHeaderBtn(GuiGraphics g, Font font, int[] box, String label, boolean active,
                                      int mx, int my, int activeBg) {
        boolean hov = inside(mx, my, box);
        if (active) {
            g.fill(box[0], box[1], box[0] + box[2], box[1] + box[3], activeBg);
        } else if (hov) {
            g.fill(box[0], box[1], box[0] + box[2], box[1] + box[3], activeBg);
        } else {
            g.fill(box[0], box[1], box[0] + box[2], box[1] + box[3], 0x1AFFFFFF);
        }
        g.renderOutline(box[0], box[1], box[2], box[3], active ? 0xBBFFFFFF : 0x33FFFFFF);
        g.drawCenteredString(font, label, box[0] + box[2] / 2, box[1] + 2,
                active || hov ? 0xFFFFFFFF : 0xFFB8C4D4);
    }

    // ------------------------------------------------------------------ input handling

    public static boolean mousePressed(QuestScreen qs, MouseButton button) {
        if (ClientQuestFile.INSTANCE == null || qs.isViewingQuest() || qs.anyModalPanelOpen()) {
            return false;
        }
        int mx = qs.getMouseX(), my = qs.getMouseY();

        // 1. Folded top-right chip clicks
        if (!isSpotlightActive()) {
            pw = pillW = 0; // left over from when it was last drawn
        } else if (!sidebarOpen) {
            if (pillW > 0 && mx >= pillX && mx < pillX + pillW && my >= pillY && my < pillY + pillH) {
                if (inside(mx, my, CLOSE_BOX)) {
                    clearSpotlight();
                } else {
                    setSidebarOpen(true);
                }
                playClick();
                return true;
            }
        } else if (pw > 0 && mx >= px && mx < px + pw && my >= py && my < py + ph) {
            // 2. Inside docked sidebar
            if (inside(mx, my, CLOSE_BOX)) {
                clearSpotlight();
                playClick();
                return true;
            }
            if (inside(mx, my, FOLD_BOX)) {
                sidebarOpen = false;
                playClick();
                return true;
            }
            if (inside(mx, my, TRACK_BOX)) {
                RouteTrackerHud.toggleTrack(targetQuestId);
                playClick();
                return true;
            }
            if (inside(mx, my, HOP_BOX)) {
                setFullChain(!fullChain);
                playClick();
                return true;
            }
            if (inside(mx, my, TARGET_CARD_BOX)) {
                Quest target = ClientQuestFile.INSTANCE.getQuest(targetQuestId);
                if (target != null) {
                    jumpToQuest(qs, target, button.isRight());
                    playClick();
                }
                return true;
            }

            if (my >= listTop && !VISIBLE_ROWS.isEmpty()) {
                int idx = scrollRow + (my - listTop) / ROW_H;
                if (idx >= scrollRow && idx < Math.min(VISIBLE_ROWS.size(), scrollRow + listRowsCapacity)) {
                    Row row = VISIBLE_ROWS.get(idx);
                    if (row instanceof Row.Section sec) {
                        switch (sec.group()) {
                            case 0 -> actionableOpen = !actionableOpen;
                            case 1 -> upstreamOpen = !upstreamOpen;
                            default -> downstreamOpen = !downstreamOpen;
                        }
                        playClick();
                        return true;
                    } else if (row instanceof Row.StepRow sr) {
                        if (Screen.hasShiftDown() || Screen.hasAltDown()) {
                            focus(sr.quest().id);
                            jumpToQuest(qs, sr.quest(), false);
                        } else {
                            long now = System.currentTimeMillis();
                            boolean dbl = button.isLeft() && lastClickedQuestId == sr.quest().id && (now - lastClickMs) < 380L;
                            lastClickedQuestId = sr.quest().id;
                            lastClickMs = now;
                            jumpToQuest(qs, sr.quest(), dbl || button.isRight());
                        }
                        playClick();
                        return true;
                    }
                }
            }
            return true; // swallow clicks inside panel backdrop
        }

        // 3. Alt + left click on a quest: spotlight on its chain, or off again. For editors that click opens the quest's
        //    settings (FTB Quests), so they start the spotlight with H and only switch quests this way.
        if (button.isLeft() && Screen.hasAltDown() && !StyleEyedropper.isActive()
                && (isSpotlightActive() || !ClientQuestFile.INSTANCE.canEdit())
                && !((QuestScreenAccessor) qs).quest_clusters$isMovingObjects()) {
            Quest hovered = hoveredOrSelectedQuest(qs, true);
            if (hovered != null) {
                toggleFor(hovered.id);
                playClick();
                return true;
            }
        }
        return false;
    }

    public static boolean mouseScrolled(QuestScreen qs, double scroll) {
        if (!isSidebarOpen() || pw <= 0 || qs.isViewingQuest() || qs.anyModalPanelOpen()) return false;
        int mx = qs.getMouseX(), my = qs.getMouseY();
        if (mx < px || mx >= px + pw || my < py || my >= py + ph) return false;
        int maxScroll = Math.max(0, VISIBLE_ROWS.size() - listRowsCapacity);
        int delta = scroll > 0 ? -2 : (scroll < 0 ? 2 : 0);
        scrollRow = Mth.clamp(scrollRow + delta, 0, maxScroll);
        return true;
    }

    public static boolean keyPressed(QuestScreen qs, Key key) {
        if (ClientQuestFile.INSTANCE == null) return false;
        boolean onCanvas = EditorKeys.onCanvas(qs);

        // 'H': Highlight quest chain for viewed quest, hovered quest, hovered cluster, or single selected quest
        if (key.is(GLFW.GLFW_KEY_H) && !Screen.hasControlDown()) {
            if (ScreenKeys.onDetails(qs) && qs.viewQuestPanel.getViewedQuest() != null) {
                Quest viewed = qs.viewQuestPanel.getViewedQuest();
                qs.closeQuest();
                focus(viewed.id);
                playClick();
                return true;
            }
            if (onCanvas) {
                Quest q = hoveredOrSelectedQuest(qs, false);
                if (q != null) {
                    toggleFor(q.id);
                    playClick();
                    return true;
                }
                if (isSpotlightActive()) {
                    if (sidebarOpen) {
                        clearSpotlight();
                    } else {
                        setSidebarOpen(true);
                    }
                    playClick();
                    return true;
                }
            }
        }

        // 'Esc' exits Spotlight cleanly before closing the quest book
        if (key.is(GLFW.GLFW_KEY_ESCAPE) && onCanvas && isSpotlightActive() && !StyleEyedropper.isActive()) {
            clearSpotlight();
            playClick();
            return true;
        }
        return false;
    }

    public static void jumpToQuest(QuestScreen qs, Quest quest, boolean openDetails) {
        if (quest == null) return;
        ClusterWidgets.reveal(quest);
        if (openDetails) {
            qs.open(quest, true);
        } else {
            Chapter cur = ((QuestScreenAccessor) qs).quest_clusters$getSelectedChapter();
            if (quest.getChapter() != null && quest.getChapter() != cur) {
                qs.open(quest.getChapter(), false);
            }
            ClusterWidgets.reveal(quest);
            double xBias = sidebarOpen
                    ? (PANEL_W * 0.45D) / Math.max(8D, CanvasCoords.cell(qs.questPanel))
                    : 0D;
            qs.questPanel.scrollTo(quest.getX() + xBias, quest.getY());
        }
    }

    private static Quest hoveredOrSelectedQuest(QuestScreen qs, boolean hoverOnly) {
        for (Widget w : qs.questPanel.getWidgets()) {
            if (w instanceof QuestButton qb && w.shouldDraw() && w.isMouseOver()) {
                return ((QuestButtonAccessor) qb).quest_clusters$getQuest();
            }
        }
        for (Widget w : qs.questPanel.getWidgets()) {
            if (w instanceof ClusterBoxWidget box && box.shouldDraw() && box.isMouseOver()) {
                QuestCluster c = ClientClusters.store().get(box.clusterId()).orElse(null);
                if (c != null && ClientQuestFile.INSTANCE != null) {
                    for (long mid : c.members()) {
                        Object o = Ftbq.lookup(ClientQuestFile.INSTANCE, mid);
                        if (o instanceof Quest q) return q;
                        if (o instanceof QuestLink l && l.getQuest().isPresent()) return l.getQuest().get();
                    }
                }
            }
        }
        if (!hoverOnly) {
            List<Movable> sel = ((QuestScreenAccessor) qs).quest_clusters$getSelectedObjects();
            for (Movable m : sel) {
                if (m instanceof Quest q) return q;
                if (m instanceof QuestLink l && l.getQuest().isPresent()) return l.getQuest().get();
            }
        }
        return null;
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
