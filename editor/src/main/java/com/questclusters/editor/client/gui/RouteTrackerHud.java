package com.questclusters.editor.client.gui;

import com.questclusters.editor.EditorConfig;
import com.questclusters.editor.data.QuestChainGraph;
import dev.architectury.event.events.client.ClientGuiEvent;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.TeamData;
import dev.ftb.mods.ftbquests.quest.task.Task;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight in-game HUD card for a pinned quest route ("📌 Track Route"): automatically displays the current
 * actionable frontier step(s) and live task progress toward the tracked target quest, advancing automatically to the
 * next step in the dependency chain as prerequisites are completed.
 */
public final class RouteTrackerHud {
    private static long trackedQuestId;
    private static long completedCelebrateUntilMs;
    private static boolean registered;

    /** Self-test inspection flag: true if the HUD rendered in the latest frame or draw call. */
    public static boolean lastRendered;

    private RouteTrackerHud() {
    }

    public static void register() {
        if (registered) return;
        registered = true;
        ClientGuiEvent.RENDER_HUD.register((graphics, delta) -> FloatingPanel.ROUTE_TRACKER.draw(graphics, () -> renderHud(graphics)));
    }

    public static void clear() {
        trackedQuestId = 0L;
        completedCelebrateUntilMs = 0L;
        lastRendered = false;
    }

    public static long trackedQuestId() {
        return trackedQuestId;
    }

    public static boolean isTracking(long questId) {
        return trackedQuestId != 0L && trackedQuestId == questId;
    }

    public static void track(long questId) {
        FloatingPanel.ROUTE_TRACKER.opened();
        trackedQuestId = questId;
        completedCelebrateUntilMs = 0L;
    }

    public static boolean toggleTrack(long questId) {
        if (questId == 0L) return false;
        if (trackedQuestId == questId) {
            clear();
            return false;
        }
        track(questId);
        return true;
    }

    public static void renderHud(GuiGraphics g) {
        lastRendered = false;
        Minecraft mc = Minecraft.getInstance();
        if (trackedQuestId == 0L || mc.player == null || mc.options.hideGui || mc.screen != null) {
            return;
        }
        if (!EditorConfig.ROUTE_TRACKER_HUD.get()) {
            return;
        }
        renderCard(g, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
    }

    /** Package-visible renderer so in-game self-tests can also verify card layout deterministically. */
    public static void renderCard(GuiGraphics g, int screenW, int screenH) {
        ClientQuestFile file = ClientQuestFile.INSTANCE;
        if (file == null || file.selfTeamData == null || trackedQuestId == 0L) return;

        Quest target = file.getQuest(trackedQuestId);
        if (target == null) {
            clear();
            return;
        }
        TeamData td = file.selfTeamData;
        long now = System.currentTimeMillis();
        if (td.isCompleted(target)) {
            if (completedCelebrateUntilMs == 0L) {
                completedCelebrateUntilMs = now + 4000L;
            } else if (now > completedCelebrateUntilMs) {
                clear();
                return;
            }
        } else {
            completedCelebrateUntilMs = 0L;
        }

        QuestChainGraph.Snapshot snap = QuestChainHud.analyzeFor(file, trackedQuestId, true);
        Font font = Minecraft.getInstance().font;

        int cardW = Math.min(176, Math.max(128, screenW / 3));
        int innerW = cardW - 12;

        List<Line> lines = new ArrayList<>();
        if (td.isCompleted(target)) {
            lines.add(new Line("✔ " + Component.translatable("quest_clusters_editor.chain.hud_done").getString(), 0xFF3BD671, null));
        } else {
            List<Long> frontier = snap.actionableIds();
            int shown = 0;
            for (long qid : frontier) {
                if (shown >= 3) break;
                Quest step = file.getQuest(qid);
                if (step == null) continue;
                shown++;
                String prefix = qid == trackedQuestId ? "◎ " : "★ ";
                String stepTitle = prefix + step.getTitle().getString();
                if (step.getChapter() != target.getChapter() && step.getChapter() != null) {
                    stepTitle += " [" + step.getChapter().getTitle().getString() + "]";
                }
                lines.add(new Line(stepTitle, qid == trackedQuestId ? 0xFFFFD86B : 0xFFFFC845, step));

                // Up to 2 incomplete tasks for the primary actionable step
                if (shown == 1) {
                    int taskShown = 0;
                    for (Task task : step.getTasks()) {
                        if (td.isCompleted(task)) continue;
                        if (taskShown >= 2) break;
                        taskShown++;
                        String prog = task.hideProgressNumbers() ? ""
                                : " (" + task.formatProgress(td, td.getProgress(task)) + "/" + task.formatMaxProgress() + ")";
                        lines.add(new Line("  • " + task.getTitle().getString() + prog, 0xFFB8C6D8, null));
                    }
                }
            }
            if (frontier.size() > 3) {
                lines.add(new Line("  +" + (frontier.size() - 3) + " …", 0xFF8A96A8, null));
            }
        }

        int cardH = 23 + Math.max(1, lines.size()) * 11 + 4;
        int x = screenW - cardW - 6;
        int y = Mth.clamp(screenH / 3, 24, Math.max(24, screenH - cardH - 28));

        g.pose().pushPose();
        g.pose().translate(0F, 0F, 150F);

        // Card backdrop
        g.fill(x + 1, y + 1, x + cardW + 1, y + cardH + 1, 0x55000000);
        g.fill(x, y, x + cardW, y + cardH, 0xCC13161E);
        g.fill(x, y, x + 2, y + cardH, td.isCompleted(target) ? 0xFF3BD671 : 0xFFFFB830);
        g.renderOutline(x, y, cardW, cardH, 0x44FFFFFF);

        // Header: target title + upstream progress badge
        String progStr = snap.totalUpstream() > 0
                ? snap.completedUpstream() + "/" + snap.totalUpstream()
                : (td.isCompleted(target) ? "100%" : "0/1");
        int progW = font.width(progStr) + 6;
        String hdr = font.plainSubstrByWidth("📌 " + target.getTitle().getString(), Math.max(40, innerW - progW - 4));
        g.drawString(font, hdr, x + 6, y + 4, 0xFFF2F6FC, false);
        g.drawString(font, progStr, x + cardW - progW, y + 4, 0xFFFFD86B, false);

        // Progress thin bar
        int barX = x + 6, barY = y + 15, barW = cardW - 12;
        g.fill(barX, barY, barX + barW, barY + 2, 0x44FFFFFF);
        float ratio = td.isCompleted(target) ? 1F
                : (snap.totalUpstream() <= 0 ? 0F : (float) snap.completedUpstream() / snap.totalUpstream());
        int fillW = Math.round(barW * Mth.clamp(ratio, 0F, 1F));
        if (fillW > 0) {
            g.fill(barX, barY, barX + fillW, barY + 2, td.isCompleted(target) ? 0xFF3BD671 : 0xFF38C8FF);
        }

        // Actionable frontier steps
        int ly = y + 20;
        for (Line line : lines) {
            int tx = x + 6;
            int avail = innerW;
            if (line.quest != null) {
                line.quest.getIcon().draw(g, tx, ly - 1, 9, 9);
                tx += 11;
                avail -= 11;
            }
            String clipped = font.plainSubstrByWidth(line.text, Math.max(30, avail));
            g.drawString(font, clipped, tx, ly, line.argb, false);
            ly += 11;
        }

        g.pose().popPose();
        lastRendered = true;
    }

    private record Line(String text, int argb, Quest quest) {
    }
}
