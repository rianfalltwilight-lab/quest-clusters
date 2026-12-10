package com.questclusters.client.gui;

import com.questclusters.client.ClientClusters;
import com.questclusters.data.QuestCluster;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * In-canvas completion micro-animations for quest clusters: smooth progress-bar fill, and a 1.4 s celebration
 * (diagonal sheen sweep, dual expanding pulse rings, elastic check-badge pop and corner sparkles) the moment a
 * cluster reaches 100% completion. If the player finishes the last quest while outside the quest book, the
 * celebration plays as soon as the cluster comes into view.
 */
public final class ClusterCompletionFx {
    public static final long DURATION_MS = 1400L;
    private static final float FILL_DURATION_MS = 520F;

    private static final class Entry {
        boolean complete;
        float fromRatio, toRatio, shownRatio;
        long ratioChangedAt;
        long celebrateAt;
        boolean pendingCelebration;
    }

    private static final Map<Long, Entry> ENTRIES = new HashMap<>();
    private static boolean baselineReady;
    private static int tickCounter;

    private ClusterCompletionFx() {
    }

    public static void clear() {
        ENTRIES.clear();
        baselineReady = false;
        tickCounter = 0;
    }

    /** Polled from client tick so completions while the quest screen is closed are queued until the player opens it. */
    public static void tick() {
        if (++tickCounter % 10 != 0) {
            return;
        }
        if (!ClientQuestFile.exists() || ClientQuestFile.INSTANCE.selfTeamData == null
                || ClientQuestFile.INSTANCE.selfTeamData.isLocked() || ClientClusters.store().size() == 0) {
            return;
        }
        long now = System.currentTimeMillis();
        Set<Long> alive = new HashSet<>();
        for (QuestCluster c : ClientClusters.store().all()) {
            alive.add(c.id());
            ClusterStatus s = ClusterStatus.of(c);
            if (s.visible() <= 0) {
                continue;
            }
            float ratio = Mth.clamp(s.completed() / (float) s.visible(), 0F, 1F);
            boolean done = s.allComplete();
            Entry e = ENTRIES.get(c.id());
            if (e == null) {
                e = new Entry();
                e.complete = done;
                e.fromRatio = e.toRatio = e.shownRatio = ratio;
                // clusters added after baseline that are not yet complete start clean; newly completed transitions fire below
                ENTRIES.put(c.id(), e);
                continue;
            }
            if (Math.abs(ratio - e.toRatio) > 1e-4F) {
                e.fromRatio = e.shownRatio;
                e.toRatio = ratio;
                e.ratioChangedAt = now;
            }
            if (!e.complete && done && baselineReady) {
                e.pendingCelebration = true;
                // show the bar filling into 100% when the player next looks at it
                e.fromRatio = Math.min(e.shownRatio, Math.max(0F, (s.visible() - 1F) / s.visible()));
            }
            e.complete = done;
        }
        ENTRIES.keySet().retainAll(alive);
        baselineReady = true;
    }

    /** Explicitly starts the completion effect on a cluster (used by self-tests and live previews). */
    public static void trigger(long clusterId) {
        long now = System.currentTimeMillis();
        Entry e = ENTRIES.computeIfAbsent(clusterId, k -> new Entry());
        e.complete = true;
        e.fromRatio = 0.6F;
        e.toRatio = 1F;
        e.shownRatio = 0.6F;
        e.ratioChangedAt = now;
        e.celebrateAt = now;
        e.pendingCelebration = false;
    }

    /** True while a celebration animation is actively playing for {@code clusterId}. */
    public static boolean isCelebrating(long clusterId) {
        Entry e = ENTRIES.get(clusterId);
        if (e == null) {
            return false;
        }
        return e.pendingCelebration || (e.celebrateAt > 0L && System.currentTimeMillis() - e.celebrateAt < DURATION_MS);
    }

    /** Smoothly interpolated progress ratio (0..1) for drawing the cluster's bottom progress bar. */
    static float displayedRatio(QuestCluster c, ClusterStatus s) {
        if (s.visible() <= 0) {
            return 0F;
        }
        long now = System.currentTimeMillis();
        float target = Mth.clamp(s.completed() / (float) s.visible(), 0F, 1F);
        Entry e = observeOnDraw(c.id(), target, s.allComplete(), now);
        if (e.ratioChangedAt <= 0L) {
            e.shownRatio = target;
            return target;
        }
        float t = Mth.clamp((now - e.ratioChangedAt) / FILL_DURATION_MS, 0F, 1F);
        float eased = 1F - (1F - t) * (1F - t) * (1F - t);
        e.shownRatio = Mth.lerp(eased, e.fromRatio, e.toRatio);
        return e.shownRatio;
    }

    /**
     * 0..1 celebration progress for a cluster being drawn right now, or {@code -1F} when idle.
     * Consumes any queued celebration the first frame the widget actually renders.
     */
    static float celebrationProgress(QuestCluster c, ClusterStatus s) {
        long now = System.currentTimeMillis();
        float target = s.visible() <= 0 ? 0F : Mth.clamp(s.completed() / (float) s.visible(), 0F, 1F);
        Entry e = observeOnDraw(c.id(), target, s.allComplete(), now);
        if (e.pendingCelebration) {
            e.pendingCelebration = false;
            e.celebrateAt = now;
            e.ratioChangedAt = now;
        }
        if (e.celebrateAt <= 0L) {
            return -1F;
        }
        long elapsed = now - e.celebrateAt;
        if (elapsed < 0L || elapsed >= DURATION_MS) {
            return -1F;
        }
        return elapsed / (float) DURATION_MS;
    }

    private static Entry observeOnDraw(long id, float ratio, boolean done, long now) {
        Entry e = ENTRIES.get(id);
        if (e == null) {
            e = new Entry();
            e.complete = done;
            e.fromRatio = e.toRatio = e.shownRatio = ratio;
            ENTRIES.put(id, e);
            return e;
        }
        if (Math.abs(ratio - e.toRatio) > 1e-4F) {
            e.fromRatio = e.shownRatio;
            e.toRatio = ratio;
            e.ratioChangedAt = now;
        }
        if (!e.complete && done && baselineReady) {
            e.pendingCelebration = true;
            e.fromRatio = Math.min(e.shownRatio, 0.75F);
        }
        e.complete = done;
        return e;
    }

    /** Scale multiplier for the corner check badge during a celebration (elastic overshoot pop). */
    static float badgeScale(float p) {
        if (p < 0F || p > 0.45F) {
            return 1F;
        }
        float t = p / 0.45F;
        // easeOutBack: 0.2 -> ~1.36 -> 1.0
        float c1 = 2.4F, c3 = c1 + 1F;
        float u = t - 1F;
        return Math.max(0.15F, 0.2F + 0.8F * (1F + c3 * u * u * u + c1 * u * u));
    }

    /**
     * Draws the celebration overlay on a collapsed box or expanded header strip: diagonal sheen sweep strictly clipped
     * inside the inner rect, two expanding pulse rings outside the border, and corner sparkles around the top-right.
     */
    static void drawOverlay(GuiGraphics g, int x, int y, int w, int h, int borderThickness, int accentRgb,
                            float p, boolean sparkles, float alpha) {
        if (p < 0F || p >= 1F || w <= 4 || h <= 4) {
            return;
        }
        // 1) Diagonal sheen sweep across the interior (0.05 .. 0.62)
        if (p >= 0.04F && p <= 0.65F) {
            float sp = (p - 0.04F) / 0.61F;
            float eased = 1F - (1F - sp) * (1F - sp);
            int ix0 = x + borderThickness, ix1 = x + w - borderThickness;
            int iy0 = y + borderThickness, iy1 = y + h - borderThickness;
            int iw = ix1 - ix0, ih = iy1 - iy0;
            if (iw > 2 && ih > 2) {
                float bandW = Math.max(8F, iw * 0.26F);
                float slant = ih * 0.55F;
                float lead = ix0 - bandW - slant + (iw + bandW * 2F + slant * 2F) * eased;
                float fade = Mth.sin(sp * Mth.PI) * alpha;
                int coreColor = ClusterRender.withAlpha(0xFFFFFF, Math.round(135 * fade));
                int glowColor = ClusterRender.withAlpha(accentRgb, Math.round(75 * fade));
                int slices = Math.min(ih, 16);
                float sliceH = ih / (float) slices;
                for (int i = 0; i < slices; i++) {
                    int sy0 = iy0 + Math.round(i * sliceH);
                    int sy1 = i == slices - 1 ? iy1 : iy0 + Math.round((i + 1) * sliceH);
                    if (sy1 <= sy0) continue;
                    float frac = (i + 0.5F) / slices;
                    float cx = lead - frac * slant;
                    int gx0 = Math.max(ix0, Math.round(cx - bandW * 0.8F));
                    int gx1 = Math.min(ix1, Math.round(cx + bandW * 0.8F));
                    if (gx1 > gx0) g.fill(gx0, sy0, gx1, sy1, glowColor);
                    int cx0 = Math.max(ix0, Math.round(cx - bandW * 0.35F));
                    int cx1 = Math.min(ix1, Math.round(cx + bandW * 0.35F));
                    if (cx1 > cx0) g.fill(cx0, sy0, cx1, sy1, coreColor);
                }
            }
        }

        // 2) Dual expanding pulse rings around the frame (0.0 .. 0.85 and 0.16 .. 1.0)
        drawPulseRing(g, x, y, w, h, accentRgb, p / 0.82F, 12F, alpha);
        drawPulseRing(g, x, y, w, h, 0xFFD86B, (p - 0.16F) / 0.84F, 18F, alpha * 0.85F);

        // 3) Golden star sparkles bursting from the top-right badge area
        if (sparkles && p >= 0.08F && p <= 0.78F) {
            float bp = (p - 0.08F) / 0.70F;
            float dist = (1F - (1F - bp) * (1F - bp)) * Math.max(10F, Math.min(w, h) * 0.55F);
            int sa = Math.round((1F - bp) * 235F * alpha);
            if (sa > 8) {
                int gold = ClusterRender.withAlpha(0xFFE57F, sa);
                int mint = ClusterRender.withAlpha(accentRgb, sa);
                float ox = x + w - 2F, oy = y + 2F;
                for (int i = 0; i < 8; i++) {
                    float ang = i * (Mth.TWO_PI / 8F) - 0.35F;
                    int px = Math.round(ox + Mth.cos(ang) * dist);
                    int py = Math.round(oy + Mth.sin(ang) * dist);
                    int r = bp < 0.45F && i % 2 == 0 ? 2 : 1;
                    g.fill(px - r, py, px + r + 1, py + 1, i % 2 == 0 ? gold : mint);
                    g.fill(px, py - r, px + 1, py + r + 1, i % 2 == 0 ? gold : mint);
                }
            }
        }
    }

    private static void drawPulseRing(GuiGraphics g, int x, int y, int w, int h, int rgb, float t, float maxExpand, float alpha) {
        if (t <= 0F || t >= 1F) {
            return;
        }
        float eased = 1F - (1F - t) * (1F - t) * (1F - t);
        int expand = Math.max(1, Math.round(eased * maxExpand));
        int ringAlpha = Math.round((1F - eased) * 190F * alpha);
        if (ringAlpha > 6) {
            ClusterRender.outline(g, x - expand, y - expand, w + expand * 2, h + expand * 2,
                    ClusterRender.withAlpha(rgb, ringAlpha), 1);
        }
    }
}
