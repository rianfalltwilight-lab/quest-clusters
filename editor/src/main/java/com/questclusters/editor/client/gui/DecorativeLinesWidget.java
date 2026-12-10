package com.questclusters.editor.client.gui;

import com.questclusters.platform.Rl;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.questclusters.api.ClusterCanvas;
import com.questclusters.editor.client.ClientEditor;
import com.questclusters.editor.data.CanvasElement;
import com.questclusters.editor.data.LinePreset;
import com.questclusters.editor.data.LineRouting;
import com.questclusters.editor.data.NodeKeys;
import dev.ftb.mods.ftblibrary.ui.Theme;
import dev.ftb.mods.ftblibrary.ui.Widget;
import dev.ftb.mods.ftblibrary.util.TooltipList;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestPanel;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestPositionableButton;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.ChapterImage;
import dev.ftb.mods.ftbquests.quest.Movable;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.QuestLink;
import dev.ftb.mods.ftbquests.quest.QuestObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Decorative lines: drawn from the first node of a line to each other node (spokes), behind quests and above
 * chapter images. Supports straight, cubic Bezier S-curve, rounded orthogonal, and single-arc routing modes.
 * A node hidden inside a collapsed cluster is drawn at the cluster box instead.
 */
public final class DecorativeLinesWidget extends Widget {
    private static final int START = 0xFF00B4B4, END = 0xFF008787; // (0,180,180) fading to 3/4 brightness
    /**
     * The line texture, repeated along the line and tinted with the colours above. Resource packs made for Quest
     * Enhance replace {@link #QE_TEXTURE}; if none does, ours is used (and can be replaced the same way).
     */
    public static final ResourceLocation QE_TEXTURE = Rl.of("quest_enhance", "textures/gui/decorative_line.png");
    public static final ResourceLocation TEXTURE = Rl.of("quest_clusters_editor", "textures/gui/decorative_line.png");
    private static ResourceLocation texture;

    /** The texture in use; looked up again after a resource reload. */
    public static ResourceLocation texture() {
        if (texture == null) {
            texture = Minecraft.getInstance().getResourceManager().getResource(QE_TEXTURE).isPresent() ? QE_TEXTURE : TEXTURE;
        }
        return texture;
    }

    public static void resourcesReloaded() {
        texture = null;
    }

    private final QuestPanel questPanel;
    private final Map<String, Widget> nodes = new HashMap<>();
    /** For the dev self-test: segments drawn in the last frame, and the texture / frame / flow / routing of the last one. */
    public static int lastDrawn;
    public static ResourceLocation lastTexture;
    public static float lastV0, lastFlow;
    public static String lastRouting = LinePreset.ROUTING_STRAIGHT;
    public static int lastPointCount;

    public DecorativeLinesWidget(QuestPanel panel) {
        super(panel);
        this.questPanel = panel;
        setDrawLayer(DrawLayer.BACKGROUND);
    }

    public void align() {
        nodes.clear();
        for (Widget w : questPanel.getWidgets()) {
            if (w instanceof QuestPositionableButton pos) {
                String key = key(pos.moveAndDeleteFocus());
                if (key != null) nodes.put(key, w);
            }
        }
        setPosAndSize(0, 0, 1, 1);
    }

    static String key(Movable m) {
        if (m instanceof Quest q) return NodeKeys.quest(q.id);
        if (m instanceof QuestLink l) return NodeKeys.link(l.id);
        if (m instanceof ChapterImage img && CanvasElement.parse(com.questclusters.platform.Ftbq.clickData(img)) instanceof CanvasElement.Anchor a) {
            return a.nodeKey();
        }
        return null;
    }

    @Override
    public boolean collidesWith(int x, int y, int w, int h) {
        return true;
    }

    @Override
    public boolean checkMouseOver(int mouseX, int mouseY) {
        return false;
    }

    @Override
    public boolean shouldAddMouseOverText() {
        return false;
    }

    @Override
    public void addMouseOverText(TooltipList list) {
    }

    @Override
    public void draw(GuiGraphics g, Theme theme, int x, int y, int w, int h) {
        QuestScreen qs = (QuestScreen) getGui();
        Chapter chapter = ((com.questclusters.mixin.client.QuestScreenAccessor) qs).quest_clusters$getSelectedChapter();
        ClientQuestFile file = ClientQuestFile.INSTANCE;
        int drawn = 0;
        if (chapter == null || file == null || file.selfTeamData == null) {
            lastDrawn = 0;
            return;
        }
        var book = ClientEditor.book();
        var extras = book.chapter(chapter.id);
        List<List<String>> lines = extras.decorativeLines;
        boolean edit = file.canEdit();
        float half = (float) (qs.getZoom() * 3D / 16D);
        for (List<String> line : lines) {
            Widget[] ends = new Widget[line.size()];
            boolean[] anchor = new boolean[line.size()];
            int resolved = 0;
            boolean hide = false;
            for (int i = 0; i < line.size(); i++) {
                Widget wd = nodes.get(line.get(i));
                if (wd == null) continue;
                Movable m = ((QuestPositionableButton) wd).moveAndDeleteFocus();
                anchor[i] = m instanceof ChapterImage;
                if (!edit && m instanceof QuestObject qo && !qo.isVisible(file.selfTeamData)) {
                    hide = true; // a line to something the player cannot see would give it away
                    break;
                }
                if (!wd.shouldDraw()) {
                    wd = ClusterCanvas.standIn(questPanel, m);
                    anchor[i] = false;
                    if (wd == null) continue;
                }
                ends[i] = wd;
                resolved++;
            }
            if (hide || resolved < 2) continue;
            int first = -1;
            for (int i = 0; i < ends.length; i++) {
                if (ends[i] != null) {
                    first = i;
                    break;
                }
            }
            Widget c = ends[first];
            // the line's look comes from the node it starts at (its own preset, else the chapter's default)
            LinePreset preset = book.preset(extras.presetFor(line.get(first)));
            String routing = preset == null ? LinePreset.ROUTING_STRAIGHT : preset.routing();
            for (int i = first + 1; i < ends.length; i++) {
                Widget o = ends[i];
                if (o == null || o == c) continue; // both inside the same collapsed cluster
                double x1 = c.getX() + c.width / 2D, y1 = c.getY() + c.height / 2D;
                double x2 = o.getX() + o.width / 2D, y2 = o.getY() + o.height / 2D;
                double chord = Math.hypot(x2 - x1, y2 - y1);
                if (chord < 1) continue;
                double trimStart = anchor[first] ? Math.min(c.width, c.height) / 2D : 0D;
                double trimEnd = anchor[i] ? Math.min(o.width, o.height) / 2D : 0D;
                double[] pts = LineRouting.buildPath(x1, y1, x2, y2, routing, trimStart, trimEnd);
                ribbon(g, pts, half, preset, routing);
                drawn++;
            }
        }
        lastDrawn = drawn;
    }

    /** Renders a textured ribbon along {@code pts} with mitered normals and continuous arc-length UVs. */
    private static void ribbon(GuiGraphics g, double[] pts, float half, LinePreset preset, String routing) {
        int n = pts.length / 2;
        if (n < 2) return;
        if (preset != null) half *= preset.width();
        if (half <= 0) return;

        double[] cum = new double[n];
        for (int i = 1; i < n; i++) {
            cum[i] = cum[i - 1] + Math.hypot(pts[i * 2] - pts[(i - 1) * 2], pts[i * 2 + 1] - pts[(i - 1) * 2 + 1]);
        }
        double totalLen = cum[n - 1];
        if (totalLen < 0.5D) return;

        // Per-vertex mitered normal (nx, ny) of magnitude ~half (clamped at 1.6*half on sharp corners)
        float[] nx = new float[n];
        float[] ny = new float[n];
        computeMiterNormals(pts, n, half, nx, ny);

        ResourceLocation presetTex = preset == null || preset.texture().isEmpty() ? null : com.questclusters.client.Textures.file(preset.texture());
        ResourceLocation tex = presetTex != null ? presetTex : texture();
        boolean customTint = preset != null && (presetTex != null || preset.color() != LinePreset.WHITE);
        int start = customTint ? preset.color() : START;
        int end = customTint ? preset.color() : END;
        if (QuestChainHud.isSpotlightActive()) {
            start = (Math.min(44, (start >>> 24)) << 24) | (start & 0x00FFFFFF);
            end = (Math.min(44, (end >>> 24)) << 24) | (end & 0x00FFFFFF);
        }

        long now = System.currentTimeMillis();
        com.questclusters.client.Textures.Frame frame = null;
        int[] size = null;
        if (tex.getPath().endsWith(".gif")) {
            tex = com.questclusters.editor.client.GifTextures.currentFrame(tex);
            if (tex == null) return;
        } else {
            size = com.questclusters.client.Textures.size(tex);
            frame = size == null ? null : com.questclusters.client.Textures.frame(tex, now);
        }
        float flow = preset == null || preset.scroll() == 0F ? 0F
                : (float) (((now % 1_000_000L) / 1000D * preset.scroll()) % 1D);

        lastTexture = tex;
        lastV0 = frame == null ? 0F : frame.v0();
        lastFlow = flow;
        lastRouting = routing;
        lastPointCount = n;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, tex);
        Matrix4f m = g.pose().last().pose();

        if (frame == null) {
            var q = com.questclusters.platform.Quads.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            for (int i = 0; i < n - 1; i++) {
                if (cum[i + 1] - cum[i] < 1e-4) continue;
                float u0 = -flow + (float) (cum[i] / (2D * half));
                float u1 = -flow + (float) (cum[i + 1] / (2D * half));
                int c0 = lerp(start, end, (float) (cum[i] / totalLen));
                int c1 = lerp(start, end, (float) (cum[i + 1] / totalLen));
                float x0 = (float) pts[i * 2], y0 = (float) pts[i * 2 + 1];
                float x1 = (float) pts[(i + 1) * 2], y1 = (float) pts[(i + 1) * 2 + 1];
                q.vertex(m, x0 + nx[i], y0 + ny[i], 0).uv(u0, 0F).color(c0).next()
                        .vertex(m, x1 + nx[i + 1], y1 + ny[i + 1], 0).uv(u1, 0F).color(c1).next()
                        .vertex(m, x1 - nx[i + 1], y1 - ny[i + 1], 0).uv(u1, 1F).color(c1).next()
                        .vertex(m, x0 - nx[i], y0 - ny[i], 0).uv(u0, 1F).color(c0).next();
            }
            q.draw();
            return;
        }

        // Animated .mcmeta texture: walk tiles along the polyline arc length so frames never bleed into neighbours
        float framePxW = (frame.u1() - frame.u0()) * size[0], framePxH = (frame.v1() - frame.v0()) * size[1];
        double tile = 2D * half * framePxW / Math.max(1F, framePxH);
        ribbonTiles(m, pts, cum, nx, ny, totalLen, tile, flow, frame, start, end, 1F);
        if (frame.next() != null && frame.blend() > 0F) {
            ribbonTiles(m, pts, cum, nx, ny, totalLen, tile, flow, frame.next(), start, end, frame.blend());
        }
    }

    private static void computeMiterNormals(double[] pts, int n, float half, float[] nx, float[] ny) {
        double[] segNx = new double[n - 1];
        double[] segNy = new double[n - 1];
        double lastVx = 0D, lastVy = 1D;
        for (int i = 0; i < n - 1; i++) {
            double dx = pts[(i + 1) * 2] - pts[i * 2];
            double dy = pts[(i + 1) * 2 + 1] - pts[i * 2 + 1];
            double l = Math.hypot(dx, dy);
            if (l > 1e-5) {
                lastVx = -dy / l;
                lastVy = dx / l;
            }
            segNx[i] = lastVx;
            segNy[i] = lastVy;
        }
        nx[0] = (float) (segNx[0] * half);
        ny[0] = (float) (segNy[0] * half);
        nx[n - 1] = (float) (segNx[n - 2] * half);
        ny[n - 1] = (float) (segNy[n - 2] * half);
        for (int i = 1; i < n - 1; i++) {
            double mx = segNx[i - 1] + segNx[i];
            double my = segNy[i - 1] + segNy[i];
            double ml = Math.hypot(mx, my);
            if (ml < 1e-4) {
                nx[i] = (float) (segNx[i] * half);
                ny[i] = (float) (segNy[i] * half);
            } else {
                mx /= ml;
                my /= ml;
                double cosHalf = mx * segNx[i] + my * segNy[i];
                double scale = cosHalf < 0.625D ? 1.6D : (1D / cosHalf);
                nx[i] = (float) (mx * half * scale);
                ny[i] = (float) (my * half * scale);
            }
        }
    }

    private static void ribbonTiles(Matrix4f m, double[] pts, double[] cum, float[] nx, float[] ny,
                                    double totalLen, double tile, float flow,
                                    com.questclusters.client.Textures.Frame f, int start, int end, float alpha) {
        if (tile < 0.5D) return;
        int n = cum.length;
        var q = com.questclusters.platform.Quads.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        int segIdx = 0;
        for (double t = -flow * tile; t < totalLen; t += tile) {
            double a = Math.max(0D, t), b = Math.min(totalLen, t + tile);
            if (b <= a + 1e-4) continue;
            while (segIdx < n - 2 && cum[segIdx + 1] <= a) segIdx++;
            int k = segIdx;
            double cur = a;
            while (cur < b - 1e-4 && k < n - 1) {
                double segEnd = cum[k + 1];
                if (segEnd <= cur + 1e-4) {
                    k++;
                    continue;
                }
                double subEnd = Math.min(b, segEnd);
                float ua = f.u((float) ((cur - t) / tile));
                float ub = f.u((float) ((subEnd - t) / tile));
                int ca = fade(lerp(start, end, (float) (cur / totalLen)), alpha);
                int cb = fade(lerp(start, end, (float) (subEnd / totalLen)), alpha);

                double segLen = Math.max(1e-6, segEnd - cum[k]);
                float fa = (float) ((cur - cum[k]) / segLen);
                float fb = (float) ((subEnd - cum[k]) / segLen);

                float x0 = (float) pts[k * 2], y0 = (float) pts[k * 2 + 1];
                float x1 = (float) pts[(k + 1) * 2], y1 = (float) pts[(k + 1) * 2 + 1];
                float ax = x0 + (x1 - x0) * fa, ay = y0 + (y1 - y0) * fa;
                float bx = x0 + (x1 - x0) * fb, by = y0 + (y1 - y0) * fb;
                float nxa = nx[k] + (nx[k + 1] - nx[k]) * fa, nya = ny[k] + (ny[k + 1] - ny[k]) * fa;
                float nxb = nx[k] + (nx[k + 1] - nx[k]) * fb, nyb = ny[k] + (ny[k + 1] - ny[k]) * fb;

                q.vertex(m, ax + nxa, ay + nya, 0).uv(ua, f.v0()).color(ca).next()
                        .vertex(m, bx + nxb, by + nyb, 0).uv(ub, f.v0()).color(cb).next()
                        .vertex(m, bx - nxb, by - nyb, 0).uv(ub, f.v1()).color(cb).next()
                        .vertex(m, ax - nxa, ay - nya, 0).uv(ua, f.v1()).color(ca).next();

                cur = subEnd;
                if (subEnd >= segEnd - 1e-4) k++;
            }
        }
        q.draw();
    }

    private static int lerp(int a, int b, float t) {
        int out = 0;
        for (int shift = 0; shift <= 24; shift += 8) {
            int ca = a >>> shift & 0xFF, cb = b >>> shift & 0xFF;
            out |= Math.round(ca + (cb - ca) * t) << shift;
        }
        return out;
    }

    private static int fade(int argb, float alpha) {
        return Math.round((argb >>> 24) * alpha) << 24 | argb & 0xFFFFFF;
    }
}
