package com.questclusters.client.gui;

import com.questclusters.platform.Rl;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Motion graphics backdrops, particle layers, fireworks, shockwave rings, 3D tumbling confetti and certificate frames
 * for {@link SettlementScreen}. Pure vector/quad rendering, so it needs no extra texture assets and scales cleanly.
 */
final class SettlementFx {
    private static final ResourceLocation ALT_FONT = Rl.of("minecraft", "alt");
    private static final ResourceLocation UNIFORM_FONT = Rl.of("minecraft", "uniform");
    private static final String[] RUNE_GLYPHS = {"A", "B", "C", "D", "E", "F", "G", "H", "K", "M", "N", "R", "S", "T", "V", "X", "Z"};
    private static final String[] MATRIX_GLYPHS = {"0", "1", "7", "9", "A", "F", "X", "#", "+", ":", "=", ">"};
    private static final int[] FIREWORK_PALETTE = {
            0xFFFFD86B, 0xFFFF6B9A, 0xFF40E0FF, 0xFF7CFC7C, 0xFFC08CFF, 0xFFFF8C42, 0xFFFFFFFF
    };

    private SettlementFx() {
    }

    /** Dynamic particle & climax stage owned by one open {@link SettlementScreen}. */
    static final class Stage {
        // confetti: x, y, vx, vy, argb, spin, spinVel, swayPhase
        private final List<float[]> confetti = new ArrayList<>();
        // rockets: x, y, vx, vy, targetY, rgb
        private final List<float[]> rockets = new ArrayList<>();
        // sparks: x, y, vx, vy, rgb, age, life
        private final List<float[]> sparks = new ArrayList<>();
        // shockwave rings: x, y, maxR, age, life, rgb
        private final List<float[]> rings = new ArrayList<>();
        private final Random rng = new Random(19L);
        private float shakeAmp;
        private int shakeTicks;
        private int spotlightTicks;
        private int glitchTicks;

        void clear() {
            confetti.clear();
            rockets.clear();
            sparks.clear();
            rings.clear();
            shakeAmp = 0F;
            shakeTicks = spotlightTicks = glitchTicks = 0;
        }

        void tick(int width, int height, boolean autoFireworks, int age) {
            if (shakeTicks > 0) {
                shakeTicks--;
                shakeAmp *= 0.76F;
            } else {
                shakeAmp = 0F;
            }
            if (spotlightTicks > 0) spotlightTicks--;
            if (glitchTicks > 0) glitchTicks--;

            if (autoFireworks && age % 24 == 4 && rockets.size() < 6) {
                launchRocket(width * (0.15F + rng.nextFloat() * 0.70F), height + 4F,
                        height * (0.18F + rng.nextFloat() * 0.36F));
            }

            for (int i = confetti.size() - 1; i >= 0; i--) {
                float[] p = confetti.get(i);
                p[7] += 0.14F;
                p[0] += p[2] + Mth.sin(p[7]) * 0.45F;
                p[1] += p[3];
                p[2] *= 0.96F;
                p[3] = Math.min(3.4F, p[3] + 0.10F);
                p[5] += p[6];
                if (p[1] > height + 16 || confetti.size() > 360) confetti.remove(i);
            }

            for (int i = rockets.size() - 1; i >= 0; i--) {
                float[] r = rockets.get(i);
                r[0] += r[2];
                r[1] += r[3];
                r[3] *= 0.96F;
                // trail spark
                sparks.add(new float[]{r[0], r[1], (rng.nextFloat() - 0.5F) * 0.4F, 0.5F, 0xFFE8A0, 0F, 9F});
                if (r[1] <= r[4] || r[3] >= -0.6F) {
                    explode(r[0], r[1], (int) r[5], 24);
                    rockets.remove(i);
                }
            }

            for (int i = sparks.size() - 1; i >= 0; i--) {
                float[] s = sparks.get(i);
                s[0] += s[2];
                s[1] += s[3];
                s[2] *= 0.93F;
                s[3] = s[3] * 0.93F + 0.075F;
                s[5] += 1F;
                if (s[5] >= s[6] || sparks.size() > 600) sparks.remove(i);
            }

            for (int i = rings.size() - 1; i >= 0; i--) {
                float[] rg = rings.get(i);
                rg[3] += 1F;
                if (rg[3] >= rg[4]) rings.remove(i);
            }
        }

        float shakeX(float partialTick) {
            return shakeAmp <= 0.1F ? 0F : Mth.sin((shakeTicks - partialTick) * 2.7F) * shakeAmp;
        }

        float shakeY(float partialTick) {
            return shakeAmp <= 0.1F ? 0F : Mth.cos((shakeTicks - partialTick) * 3.3F) * shakeAmp * 0.8F;
        }

        boolean isGlitching() {
            return glitchTicks > 0;
        }

        void shake(float amplitude, int ticks) {
            shakeAmp = Math.max(shakeAmp, amplitude);
            shakeTicks = Math.max(shakeTicks, ticks);
        }

        void startSpotlight(int ticks) {
            spotlightTicks = Math.max(spotlightTicks, ticks);
        }

        void startGlitch(int ticks) {
            glitchTicks = Math.max(glitchTicks, ticks);
        }

        void addShockwave(float x, float y, float maxRadius, int durationTicks, int rgb) {
            rings.add(new float[]{x, y, maxRadius, 0F, durationTicks, rgb & 0xFFFFFF});
        }

        void burstConfetti(float x, float y, int count) {
            for (int i = 0; i < count; i++) {
                double a = rng.nextDouble() * Math.PI * 2D;
                double v = 1.8D + rng.nextDouble() * 5.2D;
                int col = FIREWORK_PALETTE[i % FIREWORK_PALETTE.length];
                confetti.add(new float[]{
                        x, y,
                        (float) (Math.cos(a) * v),
                        (float) (Math.sin(a) * v - 2.8D),
                        col,
                        rng.nextFloat() * 6.28F,
                        0.18F + rng.nextFloat() * 0.24F,
                        rng.nextFloat() * 6.28F
                });
            }
        }

        void launchRocket(float x, float startY, float targetY) {
            int col = FIREWORK_PALETTE[rng.nextInt(FIREWORK_PALETTE.length)] & 0xFFFFFF;
            float dist = Math.max(40F, startY - targetY);
            float vy = -Math.max(4.5F, dist * 0.068F);
            rockets.add(new float[]{x, startY, (rng.nextFloat() - 0.5F) * 0.9F, vy, targetY, col});
        }

        void explode(float x, float y, int baseRgb, int count) {
            int second = FIREWORK_PALETTE[rng.nextInt(FIREWORK_PALETTE.length)] & 0xFFFFFF;
            for (int i = 0; i < count; i++) {
                double a = (Math.PI * 2D * i) / count + (rng.nextDouble() - 0.5D) * 0.18D;
                double v = 1.6D + rng.nextDouble() * 3.4D;
                int rgb = i % 3 == 0 ? second : baseRgb;
                sparks.add(new float[]{
                        x, y,
                        (float) (Math.cos(a) * v),
                        (float) (Math.sin(a) * v),
                        rgb,
                        0F,
                        18F + rng.nextInt(14)
                });
            }
            addShockwave(x, y, 42F, 12, baseRgb);
        }

        /** Interactive celebration burst (clicking the summary card or pressing C). */
        void celebrateAt(float x, float y, boolean playSound) {
            int col = FIREWORK_PALETTE[rng.nextInt(FIREWORK_PALETTE.length)] & 0xFFFFFF;
            explode(x, y, col, 30);
            burstConfetti(x, y, 36);
            shake(1.6F, 5);
            if (playSound && net.minecraft.client.Minecraft.getInstance().getSoundManager() != null) {
                var sm = net.minecraft.client.Minecraft.getInstance().getSoundManager();
                sm.play(SimpleSoundInstance.forUI(SoundEvents.FIREWORK_ROCKET_BLAST, 0.95F + rng.nextFloat() * 0.25F, 0.55F));
                sm.play(SimpleSoundInstance.forUI(SoundEvents.FIREWORK_ROCKET_TWINKLE, 1.1F, 0.4F));
            }
        }

        void renderBehindForeground(GuiGraphics g, int width, int height, float t) {
            if (spotlightTicks > 0) {
                float fade = Math.min(1F, spotlightTicks / 25F);
                float cx = width / 2F, cy = height * 0.45F;
                for (int i = 0; i < 10; i++) {
                    g.pose().pushPose();
                    g.pose().translate(cx, cy, 0F);
                    g.pose().mulPose(com.mojang.math.Axis.ZP.rotation(t / 28F + i * (Mth.TWO_PI / 10F)));
                    int a = Math.round(0x44 * fade);
                    g.fillGradient(-5, 0, 5, Math.max(width, height) / 2, (a << 24) | 0xFFE58F, 0x00FFE58F);
                    g.pose().popPose();
                }
            }
        }

        void renderOverAll(GuiGraphics g, int width, int height, float partialTick) {
            g.pose().pushPose();
            g.pose().translate(0F, 0F, 310F);

            // Shockwave rings
            for (float[] rg : rings) {
                float p = Mth.clamp((rg[3] + partialTick) / rg[4], 0F, 1F);
                float eased = 1F - (1F - p) * (1F - p) * (1F - p);
                float r = 6F + eased * rg[2];
                int a = Math.round((1F - p) * 210F);
                if (a > 6) {
                    circle(g, rg[0], rg[1], r, 24, 1.8F * (1F - p * 0.5F), (a << 24) | ((int) rg[5] & 0xFFFFFF));
                }
            }

            // Rising firework rockets
            for (float[] r : rockets) {
                int px = Math.round(r[0]), py = Math.round(r[1]);
                g.fill(px - 1, py - 2, px + 2, py + 2, 0xFFFFF4C2);
            }

            // Firework sparks
            for (float[] s : sparks) {
                float p = Mth.clamp((s[5] + partialTick) / s[6], 0F, 1F);
                if (p > 0.72F && ((int) (s[5] * 2) % 2 == 0)) continue; // end-of-life twinkle
                int a = Math.round((1F - p) * 245F);
                if (a <= 8) continue;
                int px = Math.round(s[0]), py = Math.round(s[1]);
                int col = (a << 24) | ((int) s[4] & 0xFFFFFF);
                int rad = p < 0.35F ? 2 : 1;
                g.fill(px - rad + 1, py - rad + 1, px + rad, py + rad, col);
            }

            // 3D tumbling confetti ribbons
            for (float[] p : confetti) {
                float spin = p[5] + p[6] * partialTick;
                float face = Mth.cos(spin);
                float halfW = Math.max(0.6F, Math.abs(face) * 3.2F);
                int col = (int) p[4];
                if (face > 0.65F) {
                    col = ClusterRender.lighten(col, (face - 0.65F) * 1.2F); // specular flash on turn
                }
                g.pose().pushPose();
                g.pose().translate(p[0], p[1], 0F);
                g.pose().mulPose(com.mojang.math.Axis.ZP.rotation(spin * 0.55F));
                g.fill(Math.round(-halfW), -2, Math.max(1, Math.round(halfW)), 2, col);
                g.pose().popPose();
            }

            // Glitch scan slices
            if (glitchTicks > 0) {
                Random gr = new Random(glitchTicks * 31L);
                for (int i = 0; i < 5; i++) {
                    int sy = gr.nextInt(Math.max(1, height));
                    int sh = 2 + gr.nextInt(8);
                    int col = i % 2 == 0 ? 0x3800F0FF : 0x38FF2A85;
                    g.fill(0, sy, width, sy + sh, col);
                }
            }

            g.pose().popPose();
        }
    }

    // ------------------------------------------------------------------ 4 new theme backdrops

    /** Arcade / Rhythm Result: diagonal neon speed bands + diamond grid + live audio equalizer bars. */
    static void arcadeBackdrop(GuiGraphics g, int w, int h, float t, float scroll) {
        g.fillGradient(0, 0, w, h, 0xFF0B0720, 0xFF1F092B);
        // Diagonal speed ribbons drifting across the screen
        int period = 96;
        int shift = (int) ((t * 1.4F - scroll * 0.25F) % period);
        for (int base = -h - period; base < w + h; base += period) {
            int x0 = base + shift;
            ClusterRender.line(g, x0, h + 10, x0 + h * 0.65D, -10, 10F, 0x1400F0FF);
            ClusterRender.line(g, x0 + 22, h + 10, x0 + 22 + h * 0.65D, -10, 3F, 0x1CFF2E93);
        }
        // Subtle equalizer spectrum along the bottom edge
        int bars = Math.max(16, Math.min(40, w / 14));
        float step = w / (float) bars;
        int barW = Math.max(3, (int) step - 3);
        for (int i = 0; i < bars; i++) {
            float wave = 0.45F + 0.30F * Mth.sin(t * 0.22F + i * 0.55F) + 0.25F * Mth.cos(t * 0.37F - i * 0.9F);
            int bh = Math.max(4, Math.round(wave * 34F));
            int bx = Math.round(i * step) + 1;
            int col = i % 2 == 0 ? 0x3800F0FF : 0x38FF2E93;
            g.fill(bx, h - bh, bx + barW, h, col);
            g.fill(bx, h - bh - 3, bx + barW, h - bh - 1, 0x70FFE066);
        }
        // Side tactical rails
        g.fill(8, 24, 10, h - 24, 0x5500F0FF);
        g.fill(w - 10, 24, w - 8, h - 24, 0x55FF2E93);
    }

    /** Arcane Grimoire: deep mystic parchment night + counter-rotating geometric alchemy seal & star runes. */
    static void grimoireBackdrop(GuiGraphics g, int w, int h, float t, float scroll, float suspenseCharge) {
        g.fillGradient(0, 0, w, h, 0xFF140B20, 0xFF08040E);
        float cx = w / 2F, cy = h / 2F;
        float r = Math.min(w, h) * 0.36F;
        float spin = t * (0.012F + suspenseCharge * 0.04F) - scroll * 0.002F;
        int goldOuter = ClusterRender.withAlpha(0xE6C16A, Math.round(48 + 70 * suspenseCharge));
        int goldInner = ClusterRender.withAlpha(0xFFD884, Math.round(38 + 80 * suspenseCharge));
        int violet = ClusterRender.withAlpha(0xB87CFF, Math.round(34 + 50 * suspenseCharge));

        circle(g, cx, cy, r, 32, 1.2F, goldOuter);
        circle(g, cx, cy, r * 0.86F, 32, 0.9F, violet);
        circle(g, cx, cy, r * 0.42F, 24, 1.0F, goldInner);

        // Two counter-rotated squares -> Octagram
        polygon(g, cx, cy, r * 0.85F, 4, spin, 1.0F, goldInner);
        polygon(g, cx, cy, r * 0.85F, 4, spin + Mth.PI / 4F, 1.0F, goldInner);
        // Inner counter-rotating Hexagram
        polygon(g, cx, cy, r * 0.58F, 3, -spin * 1.4F, 0.9F, violet);
        polygon(g, cx, cy, r * 0.58F, 3, -spin * 1.4F + Mth.PI, 0.9F, violet);

        // 12 zodiac tick marks & 6 orbiting star nodes
        for (int i = 0; i < 12; i++) {
            float a = spin * 0.6F + i * (Mth.TWO_PI / 12F);
            ClusterRender.line(g, cx + Mth.cos(a) * r * 0.87F, cy + Mth.sin(a) * r * 0.87F,
                    cx + Mth.cos(a) * r * 0.98F, cy + Mth.sin(a) * r * 0.98F, 1F, goldOuter);
            if (i % 2 == 0) {
                int sx = Math.round(cx + Mth.cos(-spin + a) * r * 0.86F);
                int sy = Math.round(cy + Mth.sin(-spin + a) * r * 0.86F);
                sparkle(g, sx, sy, 3, 0x90FFE7A0);
            }
        }
    }

    /** Industrial Telemetry: parallax blueprint grid + dual-trace oscilloscope waveform + HUD target brackets. */
    static void telemetryBackdrop(GuiGraphics g, int w, int h, float t, float scroll, float suspenseCharge) {
        g.fillGradient(0, 0, w, h, 0xFF051118, 0xFF03080C);
        int minor = 24, major = 96;
        int offY = ((int) (-scroll * 0.4F) % major + major) % major;
        for (int x = (w % minor) / 2; x < w; x += minor) {
            g.fill(x, 0, x + 1, h, (x % major < minor) ? 0x1F36C5E0 : 0x0D2492AA);
        }
        for (int y = offY - major; y < h; y += minor) {
            if (y < 0) continue;
            boolean maj = ((y - offY) % major + major) % major == 0;
            g.fill(0, y, w, y + 1, maj ? 0x1F36C5E0 : 0x0D2492AA);
        }
        // Live dual-channel oscilloscope waveform along the bottom telemetry strip
        int waveY = h - 24;
        int prevY1 = waveY, prevY2 = waveY;
        for (int x = 16; x < w - 16; x += 4) {
            float ph = x * 0.055F + t * 0.16F;
            int y1 = waveY + Math.round(Mth.sin(ph) * 6F * Mth.cos(ph * 0.37F));
            int y2 = waveY + Math.round(Mth.cos(ph * 1.3F - t * 0.08F) * 4F);
            if (x > 16) {
                ClusterRender.line(g, x - 4, prevY1, x, y1, 1.1F, 0x6638E8FF);
                ClusterRender.line(g, x - 4, prevY2, x, y2, 0.8F, 0x48FFB03A);
            }
            prevY1 = y1;
            prevY2 = y2;
        }
        // HUD corner lock-on brackets (tighten slightly during rank suspense)
        int inset = Math.round(10 + suspenseCharge * 18F);
        int arm = 16;
        int hudCol = suspenseCharge > 0.1F ? 0xB0FFB03A : 0x8038E8FF;
        hudCorners(g, inset, inset, w - inset * 2, h - inset * 2, arm, hudCol);
    }

    /** Retro RPG Ending: 16-bit stepped night sky + parallax pixel mountains + marching 3-hero party & RPG frame. */
    static void retroBackdrop(GuiGraphics g, int w, int h, float t, float scroll) {
        int band = h / 4;
        g.fill(0, 0, w, band, 0xFF0A0E24);
        g.fill(0, band, w, band * 2, 0xFF131D42);
        g.fill(0, band * 2, w, band * 3, 0xFF1D2D5E);
        g.fill(0, band * 3, w, h, 0xFF283E78);

        // Twinkling 16-bit pixel stars
        Random r = new Random(88L);
        for (int i = 0; i < 45; i++) {
            int sx = r.nextInt(Math.max(1, w));
            int sy = r.nextInt(Math.max(1, (int) (h * 0.68F)));
            if (((int) (t / 10F) + i) % 5 != 0) {
                int s = i % 6 == 0 ? 2 : 1;
                g.fill(sx, sy, sx + s, sy + s, i % 4 == 0 ? 0xFFFFE58A : 0xFFD8E8FF);
            }
        }

        // Parallax pixel mountain range
        int groundY = h - 22;
        int mShift = (int) ((t * 0.35F + scroll * 0.15F) % 64);
        for (int mx = -64; mx < w + 64; mx += 32) {
            int px = mx - mShift;
            int peak = 18 + Math.abs((mx / 32) * 13 % 20);
            for (int row = 0; row < peak; row += 2) {
                int span = row + 2;
                g.fill(px - span, groundY - peak + row, px + span, groundY - peak + row + 2, 0xFF0E1530);
            }
        }

        // Brick ground strip & marching 3-hero pixel party
        g.fill(0, groundY, w, groundY + 2, 0xFF5CD66E);
        g.fill(0, groundY + 2, w, h, 0xFF1B1528);
        int brickShift = (int) ((t * 0.9F) % 12);
        for (int bx = -12; bx < w + 12; bx += 12) {
            g.fill(bx - brickShift, groundY + 6, bx - brickShift + 10, groundY + 7, 0xFF33294A);
        }
        int partyX = Math.max(24, w / 8);
        drawPixelHero(g, partyX + 28, groundY, t, 0xFFE84A4A, 0xFFFFD86B, true);  // Leader with cape & sword
        drawPixelHero(g, partyX + 14, groundY, t + 3F, 0xFF4AA8FF, 0xFFC08CFF, false); // Mage
        drawPixelHero(g, partyX, groundY, t + 6F, 0xFF6BE088, 0xFFD8E2EC, false);      // Knight

        // Classic double-white RPG dialogue border around screen
        ClusterRender.outline(g, 4, 4, w - 8, h - 8, 0xCCFFFFFF, 1);
        ClusterRender.outline(g, 7, 7, w - 14, h - 14, 0x6688B4FF, 1);
    }

    private static void drawPixelHero(GuiGraphics g, int x, int groundY, float t, int tunic, int trim, boolean leader) {
        int step = ((int) (t / 5F)) % 2;
        int bob = step == 0 ? 0 : -1;
        // Legs
        g.fill(x - 2, groundY - 3, x, groundY - (step == 0 ? 0 : 1), 0xFFD0D8E8);
        g.fill(x + 1, groundY - 3, x + 3, groundY - (step == 1 ? 0 : 1), 0xFFA0AABB);
        // Cape (flutters behind)
        int capeY = groundY - 8 + (step == 0 ? 1 : 0);
        g.fill(x - 5, capeY, x - 2, capeY + 4, tunic);
        // Body & Head
        g.fill(x - 2, groundY - 8 + bob, x + 3, groundY - 3 + bob, tunic);
        g.fill(x - 2, groundY - 12 + bob, x + 3, groundY - 8 + bob, 0xFFFFD7B5);
        g.fill(x - 3, groundY - 13 + bob, x + 4, groundY - 11 + bob, trim);
        // Weapon glint
        if (leader) {
            g.fill(x + 4, groundY - 11 + bob, x + 5, groundY - 5 + bob, 0xFFE8F4FF);
        }
    }

    // ------------------------------------------------------------------ ambient particle layers

    static void driftLayer(GuiGraphics g, Font font, String kind, int width, int height, float t) {
        switch (kind) {
            case "starlight" -> {
                Random r = new Random(23L);
                for (int i = 0; i < 48; i++) {
                    float x = (r.nextFloat() * width + Mth.sin(t / 30F + i) * 8F + width) % Math.max(1, width);
                    float y = ((r.nextFloat() * height - t * (0.15F + r.nextFloat() * 0.25F)) % Math.max(1, height) + height) % Math.max(1, height);
                    float pulse = 0.5F + 0.5F * Mth.sin(t / (7F + (i % 5) * 2F) + i * 1.7F);
                    int a = Math.round(pulse * 220F);
                    if (a > 24) {
                        int rgb = i % 3 == 0 ? 0xFFE89A : i % 3 == 1 ? 0x9AE8FF : 0xFFFFFF;
                        sparkle(g, Math.round(x), Math.round(y), pulse > 0.78F ? 3 : 2, (a << 24) | rgb);
                    }
                }
            }
            case "matrix" -> {
                Random r = new Random(37L);
                int cols = Math.max(12, width / 18);
                for (int c = 0; c < cols; c++) {
                    float x = (c + 0.5F) * (width / (float) cols);
                    float speed = 0.9F + r.nextFloat() * 1.5F;
                    int span = height + 70;
                    float headY = (r.nextFloat() * span + t * speed) % span - 35;
                    for (int k = 0; k < 5; k++) {
                        int gy = Math.round(headY - k * 9);
                        if (gy < -10 || gy > height + 10) continue;
                        String ch = MATRIX_GLYPHS[(c * 7 + k + (int) (t / 4F)) % MATRIX_GLYPHS.length];
                        int col = k == 0 ? 0xCCBDFCC9 : ((Math.max(18, 130 - k * 26)) << 24) | 0x28E866;
                        g.drawString(font, Component.literal(ch).withStyle(Style.EMPTY.withFont(UNIFORM_FONT)),
                                Math.round(x), gy, col, false);
                    }
                }
            }
            case "runes" -> {
                Random r = new Random(53L);
                int span = height + 30;
                for (int i = 0; i < 34; i++) {
                    float speed = 0.25F + r.nextFloat() * 0.55F;
                    float phase = r.nextFloat() * 6.28F;
                    float y = span - ((r.nextFloat() * span + t * speed) % span) - 15;
                    float x = r.nextFloat() * width + Mth.sin(t / 22F + phase) * 10F;
                    float fade = Mth.sin(Mth.clamp((y + 15F) / span, 0F, 1F) * Mth.PI);
                    int a = Math.round(fade * 175F);
                    if (a <= 14) continue;
                    String glyph = RUNE_GLYPHS[i % RUNE_GLYPHS.length];
                    int rgb = i % 3 == 0 ? 0xC694FF : 0xFFD87A;
                    g.drawString(font, Component.literal(glyph).withStyle(Style.EMPTY.withFont(ALT_FONT)),
                            Math.round(x), Math.round(y), (a << 24) | rgb, false);
                }
            }
            default -> {
                int[] colours = switch (kind) {
                    case "sakura" -> new int[]{0xE0FFB7CE, 0xE0FF9EBB, 0xC0FFD9E5};
                    case "snow" -> new int[]{0xD8FFFFFF, 0x98E8F4FF};
                    case "embers" -> new int[]{0xE8FF9A3C, 0xC8FF5A1F, 0xB0FFD27A};
                    default -> new int[]{0xE0FFD86B, 0xE0FF6B9A, 0xE06BD7FF, 0xE08CFF6B, 0xE0C08CFF};
                };
                boolean rising = kind.equals("embers");
                boolean confetti = kind.equals("confetti");
                Random r = new Random(11L);
                int span = height + 24;
                for (int i = 0; i < 72; i++) {
                    float fall = 0.32F + r.nextFloat() * 0.85F, phase = r.nextFloat() * 6.28F;
                    float along = (r.nextFloat() * span + t * fall) % span;
                    float y = rising ? span - along - 12 : along - 12;
                    float x = r.nextFloat() * width + Mth.sin(t / 18F + phase) * (confetti ? 14F : 10F);
                    g.pose().pushPose();
                    g.pose().translate(x, y, 0F);
                    if (!kind.equals("snow") && !rising) {
                        g.pose().mulPose(com.mojang.math.Axis.ZP.rotation(phase + t / 14F));
                    }
                    int col = colours[i % colours.length];
                    if (confetti) {
                        float flip = Mth.cos(phase + t * 0.18F);
                        int hw = Math.max(1, Math.round(Math.abs(flip) * 3F));
                        if (flip > 0.65F) col = ClusterRender.lighten(col, 0.45F);
                        g.fill(-hw, -1, hw, 2, col);
                    } else {
                        int w = kind.equals("snow") || rising ? 1 + i % 2 : 3;
                        g.fill(-w / 2, -1, -w / 2 + w, kind.equals("snow") || rising ? -1 + w : 1, col);
                    }
                    g.pose().popPose();
                }
            }
        }
    }

    // ------------------------------------------------------------------ geometric primitives & certificate ornaments

    static void circle(GuiGraphics g, float cx, float cy, float r, int segments, float thickness, int argb) {
        if (r <= 1F) return;
        float px = cx + r, py = cy;
        for (int i = 1; i <= segments; i++) {
            float a = i * (Mth.TWO_PI / segments);
            float nx = cx + Mth.cos(a) * r, ny = cy + Mth.sin(a) * r;
            ClusterRender.line(g, px, py, nx, ny, thickness, argb);
            px = nx;
            py = ny;
        }
    }

    static void polygon(GuiGraphics g, float cx, float cy, float r, int sides, float angleOffset, float thickness, int argb) {
        float px = cx + Mth.cos(angleOffset) * r, py = cy + Mth.sin(angleOffset) * r;
        for (int i = 1; i <= sides; i++) {
            float a = angleOffset + i * (Mth.TWO_PI / sides);
            float nx = cx + Mth.cos(a) * r, ny = cy + Mth.sin(a) * r;
            ClusterRender.line(g, px, py, nx, ny, thickness, argb);
            px = nx;
            py = ny;
        }
    }

    static void sparkle(GuiGraphics g, int x, int y, int arm, int argb) {
        g.fill(x - arm, y, x + arm + 1, y + 1, argb);
        g.fill(x, y - arm, x + 1, y + arm + 1, argb);
        g.fill(x, y, x + 1, y + 1, ClusterRender.lighten(argb, 0.6F));
    }

    static void hudCorners(GuiGraphics g, int x, int y, int w, int h, int arm, int argb) {
        // top-left
        g.fill(x, y, x + arm, y + 1, argb);
        g.fill(x, y, x + 1, y + arm, argb);
        // top-right
        g.fill(x + w - arm, y, x + w, y + 1, argb);
        g.fill(x + w - 1, y, x + w, y + arm, argb);
        // bottom-left
        g.fill(x, y + h - 1, x + arm, y + h, argb);
        g.fill(x, y + h - arm, x + 1, y + h, argb);
        // bottom-right
        g.fill(x + w - arm, y + h - 1, x + w, y + h, argb);
        g.fill(x + w - 1, y + h - arm, x + w, y + h, argb);
    }

    /** Ornate double-border frame with corner flourishes for the closing summary certificate. */
    static void drawCertificateFrame(GuiGraphics g, int x, int y, int w, int h, int paperArgb, int accentArgb, int softAccentArgb) {
        // Soft drop shadow
        g.fill(x + 4, y + 5, x + w + 4, y + h + 5, 0x70000000);
        g.fill(x, y, x + w, y + h, paperArgb);
        // Subtle top header glow strip
        g.fillGradient(x + 1, y + 1, x + w - 1, y + 28, softAccentArgb, 0x00000000);
        g.renderOutline(x, y, w, h, accentArgb);
        g.renderOutline(x + 3, y + 3, w - 6, h - 6, softAccentArgb);
        hudCorners(g, x - 1, y - 1, w + 2, h + 2, 9, accentArgb);
        // Corner diamond studs
        int[][] corners = {{x + 3, y + 3}, {x + w - 4, y + 3}, {x + 3, y + h - 4}, {x + w - 4, y + h - 4}};
        for (int[] c : corners) {
            g.fill(c[0] - 1, c[1] - 1, c[0] + 2, c[1] + 2, accentArgb);
        }
    }

    /** Vignette focus around screen edges during the pre-rank suspense buildup. */
    static void suspenseVignette(GuiGraphics g, int w, int h, float charge) {
        if (charge <= 0.02F) return;
        int a = Math.round(charge * 130F) << 24;
        int band = Math.round(32 + charge * 42F);
        g.fillGradient(0, 0, w, band, a, 0x00000000);
        g.fillGradient(0, h - band, w, h, 0x00000000, a);
    }
}
