package com.questclusters.client.gui;

import com.questclusters.client.ClientScoring;
import com.questclusters.data.ScoreCalc;
import com.questclusters.data.SettlementSettings;
import com.questclusters.platform.Rl;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Settlement page: a slowly scrolling summary in the style of end-of-game credits. Content is the author's
 * (title, intro/outro lines, node texts, rank names, images); totals come from the team's completions.
 * The theme decides the backdrop and how the parts appear: {@code credits} (plain scroller), {@code report}
 * (a report card with a stamped rank), {@code neon} (glowing text over a starfield), {@code terminal} (typed out
 * line by line), {@code podium} (the rank badge zooms in with confetti) and {@code journey} (the nodes are stops on
 * a winding route that draws itself, with a signpost where a new chapter begins).
 * <p>
 * Pacing, in every theme: the title opens alone, parts then arrive one after another, chapter scores fill as bars,
 * the scroll stops while the rank is held back and revealed, and a summary card closes the page.
 * Space / mouse held = faster, scroll wheel = move, Enter = jump to the summary, Esc = close.
 */
public class SettlementScreen extends Screen {
    private static final float SPEED = 0.5F; // px per tick
    /** Ticks: the title alone, between two parts arriving, counting the total, before and after the rank, before the card. */
    private static final int OPENING = 40, STAGGER = 4, COUNT = 40, APPLAUSE = 30, CURTAIN = 60;
    private final Screen previous;
    private final SettlementSettings override;
    private final List<Item> items = new ArrayList<>();
    private final List<float[]> confetti = new ArrayList<>(); // x, y, vx, vy, colour, spin
    private final Random random = new Random(7L);
    private SettlementSettings settings;
    private Theme theme;
    private float scroll;
    private boolean fast;
    private int contentHeight;
    private int age;
    private int nextReveal;
    private int nodesShown;
    private int held; // ticks the scroll has been stopped for the rank
    private int ended; // ticks at the end of the page
    private int card = -1; // the tick the summary card appeared, -1 = not shown
    private boolean cardDismissed;
    private ScoreCalc.Result result;
    private SettlementSettings.Rank reached;
    private Component teamName;
    private int suspense = 20; // ticks, the author's choice
    private SimpleSoundInstance music;

    private enum Theme { CREDITS, REPORT, NEON, TERMINAL, PODIUM, JOURNEY }

    /** One part of the page. {@code shown} is the tick it first came into view (-1 = not yet). */
    private abstract static class Item {
        int height, gap;
        int shown = -1;
        /** Part of the title, on screen from the start; a node's heading (chimes); its points (pop). */
        boolean opening, node, points;

        abstract String plain();
    }

    private static final class Text extends Item {
        final FormattedCharSequence text;
        final float scale;
        final boolean title;

        Text(FormattedCharSequence text, float scale, int height, int gap, boolean title) {
            this.text = text;
            this.scale = scale;
            this.height = height;
            this.gap = gap;
            this.title = title;
        }

        String plain() {
            return SettlementScreen.plain(text);
        }
    }

    private static final class Image extends Item {
        final SettlementSettings.ImageLine image;
        final int w;

        Image(SettlementSettings.ImageLine image, int w, int h, int gap) {
            this.image = image;
            this.w = w;
            this.height = h;
            this.gap = gap;
        }

        String plain() {
            return "[image " + image.texture() + "]";
        }
    }

    /** Report card row: text on the left, points on the right. */
    private static final class Row extends Item {
        final FormattedCharSequence left;
        final Component right;

        Row(FormattedCharSequence left, Component right, int height, int gap) {
            this.left = left;
            this.right = right;
            this.height = height;
            this.gap = gap;
        }

        String plain() {
            return SettlementScreen.plain(left) + " " + right.getString();
        }
    }

    /** The total; counts up once in view for the report, neon and podium themes. */
    private static final class Total extends Item {
        final int total, max;
        final double percent;
        final boolean showMax;

        Total(int total, int max, double percent, boolean showMax, int height, int gap) {
            this.total = total;
            this.max = max;
            this.percent = percent;
            this.showMax = showMax;
            this.height = height;
            this.gap = gap;
        }

        Component text(float f) {
            int t = Math.round(total * f);
            return showMax ? Component.translatable("quest_clusters.settlement.total", t, max, String.format("%.1f", percent * f))
                    : Component.translatable("quest_clusters.settlement.total_nomax", t);
        }

        String plain() {
            return text(1F).getString();
        }
    }

    /** Journey map: a node as a stop on the route, its text outside the marker, where the route never crosses it. */
    private static final class Stop extends Item {
        final List<FormattedCharSequence> lines;
        final FormattedCharSequence chapter; // signpost, null unless this stop is the first in another chapter
        final Component pts;
        final int score;
        final boolean left; // marker and text are left of the middle
        final String plain;

        Stop(List<FormattedCharSequence> lines, FormattedCharSequence chapter, Component pts, int score, boolean left,
             String plain, int height, int gap) {
            this.lines = lines;
            this.chapter = chapter;
            this.pts = pts;
            this.score = score;
            this.left = left;
            this.plain = plain;
            this.height = height;
            this.gap = gap;
        }

        String plain() {
            return plain;
        }
    }

    /** A chapter's score as a bar that fills up. */
    private static final class Bar extends Item {
        final Component name, score;
        final float part;
        final String plain;

        Bar(Component name, int got, int max, Component plain, int height, int gap) {
            this.name = name;
            this.score = Component.literal(got + " / " + max);
            this.part = Mth.clamp(got / (float) max, 0F, 1F);
            this.plain = plain.getString();
            this.height = height;
            this.gap = gap;
        }

        String plain() {
            return plain;
        }
    }

    private static final class RankItem extends Item {
        final Component name;
        final String badge;
        final int badgeSize;

        RankItem(Component name, String badge, int badgeSize, int height, int gap) {
            this.name = name;
            this.badge = badge;
            this.badgeSize = badgeSize;
            this.height = height;
            this.gap = gap;
        }

        String plain() {
            return name.getString();
        }
    }

    public SettlementScreen(Screen previous) {
        this(previous, null);
    }

    /** @param override settings to show instead of the synced ones (editor preview, self-test) */
    public SettlementScreen(Screen previous, SettlementSettings override) {
        super(Component.translatable("quest_clusters.settlement.screen"));
        this.previous = previous;
        this.override = override;
    }

    @Override
    protected void init() {
        items.clear();
        settings = override != null ? override : ClientScoring.settings();
        SettlementSettings s = settings;
        suspense = Math.round(s.staging().suspense() * 20F);
        theme = Theme.values()[Math.max(0, SettlementSettings.THEMES.indexOf(s.theme()))];
        ScoreCalc.Result r = ClientScoring.myResult();
        result = r;
        reached = null;
        age = nextReveal = nodesShown = held = ended = 0;
        card = -1;
        cardDismissed = false;
        confetti.clear();
        int wrap = contentWidth() - 20;

        line(s.title(), 2F, 24, wrap, true);
        items.forEach(i -> {
            i.opening = true;
            i.shown = 0;
        });
        var td = ClientQuestFile.INSTANCE != null ? ClientQuestFile.INSTANCE.selfTeamData : null;
        Component team = null;
        var teams = dev.ftb.mods.ftbteams.api.FTBTeamsAPI.api();
        if (teams.isClientManagerLoaded() && teams.getClientManager().selfTeam() != null) {
            team = teams.getClientManager().selfTeam().getName(); // display name, like the leaderboard
        } else if (td != null) {
            team = Component.literal(td.getName());
        }
        teamName = team;
        if (team != null) add(team.copy().withStyle(ChatFormatting.GRAY), 1F, 24, wrap, false);
        for (String l : s.intro()) line(l, 1F, 6, wrap, false);
        if (!s.intro().isEmpty()) gap(18);

        int stops = 0;
        Object lastChapter = null;
        for (ScoreCalc.Node n : r.nodes()) {
            Component pts = n.score() == 0 ? null : Component.translatable("quest_clusters.settlement.points", (n.score() > 0 ? "+" : "") + n.score())
                    .withStyle(n.score() > 0 ? ChatFormatting.GREEN : ChatFormatting.RED);
            int first = items.size();
            if (theme == Theme.JOURNEY && SettlementSettings.ImageLine.parse(n.text()) == null) {
                var quest = ClientQuestFile.INSTANCE.getQuest(n.questId());
                var chapter = quest == null ? null : quest.getChapter();
                FormattedCharSequence sign = null;
                if (chapter != null && chapter != lastChapter) {
                    lastChapter = chapter;
                    sign = font.split(chapter.getTitle(), textWidth()).get(0);
                }
                Component text = ClusterText.text(n.text());
                List<FormattedCharSequence> split = font.split(text, textWidth());
                int h = split.size() * font.lineHeight + (sign == null ? 0 : font.lineHeight + 2) + (pts == null ? 0 : font.lineHeight + 2);
                Stop stop = new Stop(split, sign, pts, n.score(), stops++ % 2 == 0,
                        text.getString() + (pts == null ? "" : " " + pts.getString()), Math.max(30, h + 6), 10);
                stop.node = true;
                items.add(stop);
                continue;
            }
            if (theme == Theme.REPORT && SettlementSettings.ImageLine.parse(n.text()) == null) {
                // one row per node: the text wrapped in the left part, points on the last line's right
                int right = pts == null ? 0 : font.width(pts) + 12;
                List<FormattedCharSequence> split = font.split(style(ClusterText.text(n.text())), Math.max(20, wrap - right));
                for (int i = 0; i < split.size(); i++) {
                    boolean last = i == split.size() - 1;
                    items.add(new Row(split.get(i), last && pts != null ? pts : Component.empty(), font.lineHeight, last ? 6 : 1));
                }
                if (items.size() > first) items.get(first).node = true;
                continue;
            }
            line(n.text(), 1.2F, 2, wrap, false);
            if (items.size() > first) items.get(first).node = true;
            if (pts != null) {
                int at = items.size();
                add(pts, 0.9F, 10, wrap, false);
                items.get(at).points = true;
            } else {
                gap(10);
            }
        }
        if (r.nodes().isEmpty()) add(Component.translatable("quest_clusters.settlement.no_nodes").withStyle(ChatFormatting.DARK_GRAY), 1F, 10, wrap, false);
        gap(20);

        if (!r.perChapter().isEmpty()) {
            add(Component.translatable("quest_clusters.settlement.chapters").withStyle(ChatFormatting.GOLD), 1.1F, 8, wrap, false);
            r.perChapter().forEach((chapterId, v) -> {
                var ch = ClientQuestFile.INSTANCE.getChapter(chapterId);
                Component name = ch != null ? ch.getTitle() : Component.literal("?");
                if (s.showMax() && v[1] > 0) { // a bar gives the maximum away: only where it is shown anyway
                    items.add(new Bar(style(name), v[0], v[1], Component.translatable("quest_clusters.settlement.chapter_line",
                            name, v[0], v[1]), font.lineHeight + 6, 5));
                } else {
                    add(s.showMax() ? Component.translatable("quest_clusters.settlement.chapter_line", name, v[0], v[1])
                            : Component.translatable("quest_clusters.settlement.chapter_line_nomax", name, v[0]), 1F, 3, wrap, false);
                }
            });
            gap(20);
        }

        items.add(new Total(r.total(), r.max(), r.percent(), s.showMax(), (int) (font.lineHeight * 1.4F), 10));
        SettlementSettings.Rank rank = s.showMax() && r.max() > 0 ? s.rankOf(r.percent()) : null;
        if (rank != null && (!rank.name().isEmpty() || !rank.image().isEmpty())) {
            add(Component.translatable("quest_clusters.settlement.rank"), 1F, 4, wrap, false);
            int badge = rank.image().isEmpty() ? 0 : rank.size();
            int h = badge + (rank.name().isEmpty() ? 0 : (int) (font.lineHeight * 3F) + (badge > 0 ? 6 : 0));
            items.add(new RankItem(style(ClusterText.text(rank.name())), rank.image(), badge, h, 24));
            reached = rank;
        }
        for (String l : s.outro()) line(l, 1F, 6, wrap, false);

        contentHeight = 0;
        for (Item i : items) contentHeight += i.height + i.gap;
        scroll = -height * 0.4F; // the title just above the middle for the opening
        startMusic();
    }

    /** Journey map: how far a marker sits from the middle. */
    private int sway() {
        return contentWidth() / 10;
    }

    private int textWidth() {
        return Math.max(60, contentWidth() / 2 - sway() - 16);
    }

    private float markerX(Stop stop) {
        return width / 2F + (stop.left ? -sway() : sway());
    }

    /** The route between the stops that have arrived, each leg growing towards its new stop. Under all the text. */
    private void route(GuiGraphics g, float t) {
        float y = -scroll, fromX = width / 2F, fromY = Float.NaN;
        for (Item item : items) {
            if (item instanceof Stop) {
                Stop stop = (Stop) item;
                if (stop.shown < 0) return;
                float x = markerX(stop), cy = y + stop.height / 2F;
                if (!Float.isNaN(fromY)) {
                    float grown = ease(Mth.clamp((t - stop.shown) / 12F, 0F, 1F));
                    int dashes = Math.max(1, (int) (Math.hypot(x - fromX, cy - fromY) / 7F));
                    for (int i = 0; i <= dashes * grown; i++) {
                        float f = i / (float) dashes;
                        // sideways follows an S curve, so the route winds
                        int px = Math.round(Mth.lerp(f * f * (3F - 2F * f), fromX, x)), py = Math.round(Mth.lerp(f, fromY, cy));
                        if (py > -4 && py < height + 4) g.fill(px - 1, py - 1, px + 2, py + 2, 0xC0E8D9A8);
                    }
                }
                fromX = x;
                fromY = cy;
            }
            y += item.height + item.gap;
        }
    }

    private void stop(GuiGraphics g, Stop stop, float y, float since, float t, float alpha) {
        float x = markerX(stop), cy = y + stop.height / 2F;
        // the marker pops up when the route reaches it
        float f = Mth.clamp((since - 8F) / 8F, 0F, 1F);
        if (f > 0F) {
            g.pose().pushPose();
            pop(g, x, cy, f < 0.7F ? f / 0.7F * 1.3F : 1.3F - (f - 0.7F) / 0.3F * 0.3F);
            int colour = stop.score > 0 ? 0xFF7BD66A : stop.score < 0 ? 0xFFE06A5A : 0xFFE8D9A8;
            diamond(g, (int) x, (int) cy, 7, 0xFF2A2418);
            diamond(g, (int) x, (int) cy, 5, colour);
            g.pose().popPose();
        }
        int textY = (int) (cy - (stop.height - 6) / 2F);
        if (stop.chapter != null) {
            beside(g, stop, stop.chapter, x, textY, t, alpha, 0xE8D9A8);
            textY += font.lineHeight + 2;
        }
        for (FormattedCharSequence line : stop.lines) {
            beside(g, stop, line, x, textY, t, alpha, 0xFFFFFF);
            textY += font.lineHeight;
        }
        if (stop.pts != null) beside(g, stop, stop.pts.getVisualOrderText(), x, textY + 2, t, alpha, 0xFFFFFF);
    }

    private void beside(GuiGraphics g, Stop stop, FormattedCharSequence seq, float markerX, int y, float t, float alpha, int rgb) {
        if (alpha < 0.05F) return;
        float x = stop.left ? markerX - 14 - font.width(seq) : markerX + 14;
        g.drawString(font, seq, (int) x, y, argb(alpha, rgb), true);
    }

    private static void diamond(GuiGraphics g, int x, int y, int r, int colour) {
        for (int dy = -r; dy <= r; dy++) {
            int w = r - Math.abs(dy);
            g.fill(x - w, y + dy, x + w + 1, y + dy + 1, colour);
        }
    }

    /** Hills scattered over the map, drifting slower than the route. */
    private void terrain(GuiGraphics g) {
        Random r = new Random(17L);
        int span = height + 40;
        for (int i = 0; i < 40; i++) {
            int x = r.nextInt(Math.max(1, width));
            int y = (int) (((r.nextInt(span) - scroll * 0.5F) % span + span) % span) - 20;
            int size = 4 + r.nextInt(8);
            for (int row = 0; row < size; row++) g.fill(x - row, y + row, x + row + 1, y + row + 1, i % 3 == 0 ? 0x30A8C89A : 0x20000000);
        }
    }

    private int contentWidth() {
        return Math.min(width - 40, theme == Theme.JOURNEY ? 420 : theme == Theme.REPORT ? 380 : 360);
    }

    /** An author line: an image ({image:…}) or text. */
    private void line(String raw, float scale, int gap, int wrap, boolean title) {
        SettlementSettings.ImageLine img = SettlementSettings.ImageLine.parse(raw);
        if (img == null) {
            add(ClusterText.text(raw), scale, gap, wrap, title);
            return;
        }
        int w = img.width(), h = img.height();
        var rl = com.questclusters.client.Textures.file(img.texture());
        int[] size = rl == null ? null : com.questclusters.client.Textures.size(rl);
        int tw = size == null ? 64 : frameWidth(rl, size), th = size == null ? 64 : size[2]; // one frame of an animation
        if (w <= 0 && h <= 0) {
            w = tw;
            h = th;
        } else if (h <= 0) {
            h = Math.max(1, w * th / Math.max(1, tw));
        } else if (w <= 0) {
            w = Math.max(1, h * tw / Math.max(1, th));
        }
        if (w > wrap) {
            h = h * wrap / w;
            w = wrap;
        }
        items.add(new Image(img, w, h, gap));
    }

    private Component style(Component c) {
        return theme == Theme.TERMINAL ? c.copy().withStyle(st -> st.withFont(Rl.of("minecraft", "uniform"))) : c;
    }

    private void add(Component c, float scale, int gap, int wrap, boolean title) {
        List<FormattedCharSequence> split = font.split(style(c), Math.max(20, (int) (wrap / scale)));
        for (int i = 0; i < split.size(); i++) {
            items.add(new Text(split.get(i), scale, (int) (font.lineHeight * scale), i == split.size() - 1 ? gap : 1, title));
        }
    }

    private void gap(int px) {
        items.add(new Text(FormattedCharSequence.EMPTY, 1F, font.lineHeight, px, false));
    }

    @Override
    public void tick() {
        age++;
        for (int i = confetti.size() - 1; i >= 0; i--) {
            float[] p = confetti.get(i);
            p[0] += p[2];
            p[1] += p[3];
            p[2] *= 0.98F;
            p[3] += 0.12F;
            p[5] += 0.2F;
            if (p[1] > height + 10) confetti.remove(i);
        }
        if (age < OPENING && !fast) return;
        advance();
        reveal();
        if (card < 0 && !cardDismissed && scroll >= end() && rankSettled()) {
            ended += fast ? 4 : 1;
            if (ended >= CURTAIN) card = age;
        }
    }

    /** The author's music, looping; kept when the window is resized. */
    private void startMusic() {
        var id = sound(settings.staging().music());
        if (music != null || id == null || minecraft == null) return;
        minecraft.getMusicManager().stopPlaying();
        music = new SimpleSoundInstance(id, SoundSource.MUSIC, 1F, 1F, RandomSource.create(), true, 0,
                SoundInstance.Attenuation.NONE, 0D, 0D, 0D, true);
        minecraft.getSoundManager().play(music);
    }

    private static net.minecraft.resources.ResourceLocation sound(String id) {
        var rl = id.isEmpty() ? null : net.minecraft.resources.ResourceLocation.tryParse(id);
        return rl == null ? null : Rl.of(rl.getNamespace(), rl.getPath());
    }

    @Override
    public void removed() {
        if (music != null) {
            minecraft.getSoundManager().stop(music);
            music = null;
        }
        super.removed();
    }

    /** For the dev self-test. */
    public boolean musicStarted() {
        return music != null;
    }

    private float end() {
        return contentHeight - height * 0.4F;
    }

    /** Scrolls on, except that it waits for the rank: first for the total to count up, then for the reveal. */
    private void advance() {
        float speed = settings.staging().speed();
        float next = Math.min(Math.max(scroll, end()), scroll + SPEED * (fast ? 6F * Math.max(1F, speed) : speed));
        RankItem rank = rankItem();
        if (rank != null && held < suspense + APPLAUSE) {
            float stop = top(rank) + rank.height / 2F - height * 0.55F;
            if (next >= stop) {
                next = Math.max(scroll, stop);
                Item total = totalItem();
                if (total != null && total.shown >= 0 && (age - total.shown >= COUNT || fast)) {
                    held += fast ? 4 : 1;
                    if (held >= suspense) show(rank);
                }
            }
        }
        scroll = next;
    }

    /** Parts come in one at a time as they reach the lower part of the screen; nothing passes a hidden rank. */
    private void reveal() {
        float y = -scroll;
        for (Item item : items) {
            if (item.shown < 0) {
                if (item instanceof RankItem || y >= height * 0.85F) return;
                boolean empty = item instanceof Text && length(((Text) item).text) == 0;
                // far up already (fast scrolling): no point in queueing
                if (!empty && !fast && y > height * 0.4F && age < nextReveal) return;
                show(item);
                if (!empty) nextReveal = age + STAGGER;
            }
            y += item.height + item.gap;
        }
    }

    private void show(Item item) {
        if (item.shown >= 0) return;
        item.shown = age;
        if (item instanceof RankItem) {
            reveal((RankItem) item, width / 2F, -scroll + top(item) + item.height / 2F);
        } else if (item.node && !fast && minecraft != null) {
            // each node a little higher than the one before
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP,
                    Math.min(1.6F, 0.8F + 0.06F * nodesShown++), 0.2F));
        }
    }

    /** Distance of an item's top edge from the start of the content. */
    private float top(Item item) {
        float y = 0F;
        for (Item i : items) {
            if (i == item) break;
            y += i.height + i.gap;
        }
        return y;
    }

    private RankItem rankItem() {
        for (Item i : items) if (i instanceof RankItem) return (RankItem) i;
        return null;
    }

    private Item totalItem() {
        for (Item i : items) if (i instanceof Total) return i;
        return null;
    }

    private boolean rankSettled() {
        RankItem rank = rankItem();
        return rank == null || rank.shown >= 0;
    }

    /** Enter: everything at once, ending on the summary card. */
    public void showSummary() {
        RankItem rank = rankItem();
        boolean unseen = rank != null && rank.shown < 0;
        for (Item i : items) {
            if (i.shown < 0) i.shown = Math.max(0, age - 200);
        }
        held = suspense + APPLAUSE;
        age = Math.max(age, OPENING);
        scroll = Math.max(scroll, end());
        card = age;
        if (unseen) reveal(rank, width / 2F, height / 2F);
    }

    /** For the dev self-test. */
    public int lineCount() {
        return items.size();
    }

    public int shownCount() {
        return (int) items.stream().filter(i -> i.shown >= 0).count();
    }

    public int stopCount() {
        return (int) items.stream().filter(i -> i instanceof Stop).count();
    }

    public int openingCount() {
        return (int) items.stream().filter(i -> i.opening).count();
    }

    public boolean rankRevealed() {
        return rankItem() != null && rankItem().shown >= 0;
    }

    public boolean summaryShown() {
        return card >= 0;
    }

    public List<String> plainLines() {
        List<String> out = new ArrayList<>();
        for (Item i : items) out.add(i.plain());
        return out;
    }

    /** For the dev self-test: jumps to the end and shows every part as if it had been in view for a while. */
    public void skipToEnd() {
        scroll = Math.max(-height * 0.6F, contentHeight - height * 0.9F);
        age = Math.max(age, 200);
        held = suspense + APPLAUSE;
        for (Item i : items) {
            if (i.shown < 0 || i.opening) {
                i.shown = 0;
                if (i instanceof RankItem) reveal((RankItem) i, width / 2F, height / 2F);
            }
        }
    }

    public String theme() {
        return settings.theme();
    }

    private static String plain(FormattedCharSequence seq) {
        StringBuilder sb = new StringBuilder();
        seq.accept((i, style, cp) -> {
            sb.appendCodePoint(cp);
            return true;
        });
        return sb.toString();
    }

    /** The first {@code n} characters of a line (typewriter). */
    private static FormattedCharSequence prefix(FormattedCharSequence seq, int n) {
        return sink -> {
            int[] c = {0};
            return seq.accept((i, st, cp) -> c[0]++ < n && sink.accept(i, st, cp));
        };
    }

    /** The same line with every colour removed, so a glow pass draws in one colour. */
    private static FormattedCharSequence uncoloured(FormattedCharSequence seq) {
        return sink -> seq.accept((i, st, cp) -> sink.accept(i, st.withColor((TextColor) null), cp));
    }

    private static int length(FormattedCharSequence seq) {
        int[] c = {0};
        seq.accept((i, st, cp) -> {
            c[0]++;
            return true;
        });
        return c[0];
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        float t = age + partialTick;
        backdrop(g, t);
        drift(g, t);
        float y = -scroll;
        int cw = contentWidth(), left = (width - cw) / 2;
        if (theme == Theme.REPORT) paper(g, left - 10, (int) y - 20, cw + 20, contentHeight + 40);
        if (theme == Theme.JOURNEY) route(g, t);
        int typing = -1; // terminal: the line being typed gets the cursor
        float typingX = 0, typingY = 0;
        for (Item item : items) {
            if (item.shown >= 0 && y + item.height > -40 && y < height + 40) {
                float since = Math.max(0F, t - item.shown);
                // arriving: from the left and from transparent (the terminal types instead, the rank has its own)
                float in = theme == Theme.TERMINAL || item instanceof RankItem ? 1F : ease(Mth.clamp(since / 8F, 0F, 1F));
                // a stop's marker stays on the route; its text only fades
                float slide = item.opening || item.points || item instanceof Stop ? 0F : (in - 1F) * 24F;
                g.pose().pushPose();
                g.pose().translate(slide, 0F, 0F);
                if (item.opening) pop(g, width / 2F, y + item.height / 2F, 1F + 0.5F * (1F - ease(Mth.clamp(t / 12F, 0F, 1F))));
                if (item.points) pop(g, width / 2F, y + item.height / 2F, 1F + 0.8F * (1F - in));
                float alpha = item.opening ? Mth.clamp(t / 12F, 0F, 1F) : in;
                if (item instanceof Text) {
                    Text tx = (Text) item;
                    FormattedCharSequence seq = tx.text;
                    if (theme == Theme.TERMINAL) {
                        int len = length(seq), n = Mth.floor(since * 2.5F);
                        if (n < len) {
                            seq = prefix(seq, n);
                            typing = 1;
                        }
                        int w = (int) (font.width(seq) * tx.scale);
                        float x = (width - (int) (font.width(tx.text) * tx.scale)) / 2F;
                        text(g, seq, x, y, tx.scale, tx.title, t, alpha);
                        if (typing == 1) {
                            typing = 0;
                            typingX = x + w;
                            typingY = y;
                        }
                    } else {
                        int w = (int) (font.width(seq) * tx.scale);
                        text(g, seq, (width - w) / 2F, y, tx.scale, tx.title, t, alpha);
                    }
                } else if (item instanceof Image) {
                    Image im = (Image) item;
                    int x = im.image.align() == SettlementSettings.ImageLine.LEFT ? left
                            : im.image.align() == SettlementSettings.ImageLine.RIGHT ? left + cw - im.w : (width - im.w) / 2;
                    ClusterRender.textureFill(g, im.image.texture(), com.questclusters.data.ClusterStyle.MODE_STRETCH, 0,
                            x, (int) y, im.w, im.height, 1F, alpha);
                } else if (item instanceof Row) {
                    Row row = (Row) item;
                    text(g, row.left, left + 4, y, 1F, false, t, alpha);
                    int rw = font.width(row.right);
                    if (rw > 0) {
                        int lw = font.width(row.left);
                        for (int dx = left + 8 + lw; dx < left + cw - rw - 8; dx += 4) g.fill(dx, (int) y + 7, dx + 1, (int) y + 8, 0x60503820);
                        if (alpha > 0.05F) g.drawString(font, row.right, left + cw - rw - 4, (int) y, argb(alpha, 0x3B2A1A), false);
                    }
                } else if (item instanceof Total) {
                    Total tot = (Total) item;
                    float f = ease(Mth.clamp(since / COUNT, 0F, 1F));
                    FormattedCharSequence seq = style(tot.text(f)).getVisualOrderText();
                    text(g, seq, (width - font.width(seq) * 1.4F) / 2F, y, 1.4F, theme == Theme.NEON, t, alpha);
                } else if (item instanceof Stop) {
                    stop(g, (Stop) item, y, since, t, alpha);
                } else if (item instanceof Bar) {
                    bar(g, (Bar) item, left + 24, y, cw - 48, since, t, alpha);
                } else if (item instanceof RankItem) {
                    rank(g, (RankItem) item, y, since, t);
                }
                g.pose().popPose();
            }
            y += item.height + item.gap;
        }
        if (typing == 0 && card < 0 && (age / 8) % 2 == 0) g.fill((int) typingX + 1, (int) typingY, (int) typingX + 6, (int) typingY + 8, 0xFF33FF66);
        overlay(g, t);
        if (card >= 0) summary(g, t);
        g.pose().pushPose();
        g.pose().translate(0F, 0F, 300F); // confetti over the summary card too
        for (float[] p : confetti) {
            g.pose().pushPose();
            g.pose().translate(p[0], p[1], 0);
            g.pose().mulPose(com.mojang.math.Axis.ZP.rotation(p[5]));
            g.fill(-2, -1, 2, 1, (int) p[4]);
            g.pose().popPose();
        }
        g.pose().popPose();
        // controls hint for the first few seconds only, so it never sits on top of the scrolling text for long
        int alpha = age < 80 ? 0xC0 : Math.max(0, 0xC0 - (age - 80) * 8);
        if (alpha > 8) {
            g.fill(0, height - 16, width, height, (alpha / 2) << 24);
            g.drawCenteredString(font, Component.translatable("quest_clusters.settlement.hint"), width / 2, height - 12, (alpha << 24) | 0x999999);
        }
    }

    private static float ease(float f) {
        return 1F - (1F - f) * (1F - f) * (1F - f);
    }

    private static void pop(GuiGraphics g, float x, float y, float scale) {
        g.pose().translate(x, y, 0F);
        g.pose().scale(scale, scale, 1F);
        g.pose().translate(-x, -y, 0F);
    }

    private static int argb(float alpha, int rgb) {
        return (Mth.clamp((int) (alpha * 255F), 0, 255) << 24) | (rgb & 0xFFFFFF);
    }

    private int accent() {
        return switch (theme) {
            case REPORT -> 0xC0392B;
            case NEON -> 0x40E0FF;
            case TERMINAL -> 0x33FF66;
            case PODIUM -> 0xFFD86B;
            case JOURNEY -> 0x7BD66A;
            default -> 0xE0E0E0;
        };
    }

    private void bar(GuiGraphics g, Bar bar, int x, float y, int w, float since, float t, float alpha) {
        float filled = ease(Mth.clamp(since / 30F, 0F, 1F)) * bar.part;
        text(g, bar.name.getVisualOrderText(), x, y, 1F, false, t, alpha);
        FormattedCharSequence score = style(bar.score).getVisualOrderText();
        text(g, score, x + w - font.width(score), y, 1F, false, t, alpha);
        int by = (int) y + font.lineHeight + 1;
        g.fill(x, by, x + w, by + 4, argb(alpha * 0.25F, theme == Theme.REPORT ? 0x503820 : 0xFFFFFF));
        g.fill(x, by, x + Math.round(w * filled), by + 4, argb(alpha, accent()));
        if (bar.part >= 1F && since > 30F && since < 44F) { // a full chapter flashes once
            g.fill(x - 1, by - 1, x + w + 1, by + 5, argb((44F - since) / 14F * 0.8F, 0xFFFFFF));
        }
    }

    /** The closing card: the whole result on one screen. */
    private void summary(GuiGraphics g, float t) {
        float in = ease(Mth.clamp((t - card) / 12F, 0F, 1F));
        int badge = reached == null || reached.image().isEmpty() ? 0 : Math.min(48, reached.size());
        List<Component> facts = new ArrayList<>();
        if (settings.showMax() && !result.perChapter().isEmpty()) {
            long full = result.perChapter().values().stream().filter(v -> v[1] > 0 && v[0] >= v[1]).count();
            facts.add(Component.translatable("quest_clusters.settlement.summary_chapters", full, result.perChapter().size()));
        }
        facts.add(Component.translatable("quest_clusters.settlement.summary_nodes", result.nodes().size()));

        List<FormattedCharSequence> title = font.split(style(ClusterText.text(settings.title())), 150);
        int w = Math.min(width - 20, 260);
        int h = 20 + title.size() * 14 + (teamName == null ? 0 : 12) + 28 + (reached == null ? 0 : badge + 36) + facts.size() * 12;
        float scale = Math.min(1F, (height - 24F) / h); // small windows: the whole card still fits
        g.pose().pushPose();
        g.pose().translate(width / 2F, height / 2F, 200F);
        g.fill(-width / 2 - 1, -height / 2 - 1, width / 2 + 1, height / 2 + 1, argb(in * 0.72F, 0));
        g.pose().scale(scale * (0.9F + 0.1F * in), scale * (0.9F + 0.1F * in), 1F);
        int x = -w / 2, y = -h / 2;
        int paper = switch (theme) {
            case REPORT -> 0xF3E9D2;
            case NEON -> 0x120B2A;
            case TERMINAL -> 0x050A06;
            case PODIUM -> 0x1C0F24;
            case JOURNEY -> 0x23301F;
            default -> 0x141414;
        };
        g.fill(x, y, x + w, y + h, argb(in, paper));
        g.renderOutline(x, y, w, h, argb(in, accent()));
        g.renderOutline(x + 3, y + 3, w - 6, h - 6, argb(in * 0.4F, accent()));
        int at = y + 10;
        for (FormattedCharSequence line : title) {
            centred(g, line, at, 1.4F, true, t, in);
            at += 14;
        }
        if (teamName != null) {
            centred(g, style(teamName.copy().withStyle(ChatFormatting.GRAY)).getVisualOrderText(), at + 2, 1F, false, t, in);
            at += 12;
        }
        Component total = settings.showMax()
                ? Component.translatable("quest_clusters.settlement.total", result.total(), result.max(), String.format("%.1f", result.percent()))
                : Component.translatable("quest_clusters.settlement.total_nomax", result.total());
        centred(g, style(total).getVisualOrderText(), at + 10, 1.3F, false, t, in);
        at += 28;
        if (reached != null) {
            if (badge > 0) {
                var rl = com.questclusters.client.Textures.file(reached.image());
                int[] size = rl == null ? null : com.questclusters.client.Textures.size(rl);
                int bw = size == null ? badge : Math.max(1, badge * frameWidth(rl, size) / Math.max(1, size[2]));
                ClusterRender.textureFill(g, reached.image(), com.questclusters.data.ClusterStyle.MODE_STRETCH, 0, -bw / 2, at, bw, badge, 1F, in);
                at += badge + 4;
            }
            centred(g, style(ClusterText.text(reached.name())).getVisualOrderText(), at + 2, 3F, false, t, in);
            at += 32;
        }
        for (Component fact : facts) {
            centred(g, style(fact).getVisualOrderText(), at, 1F, false, t, in);
            at += 12;
        }
        g.pose().popPose();
    }

    private void centred(GuiGraphics g, FormattedCharSequence seq, float y, float scale, boolean title, float t, float alpha) {
        text(g, seq, -font.width(seq) * scale / 2F, y, scale, title, t, alpha);
    }

    /** One line of text in the theme's colour and effect. */
    private void text(GuiGraphics g, FormattedCharSequence seq, float x, float y, float scale, boolean title, float t, float alpha) {
        if (alpha < 0.05F) return; // the font draws a near-zero alpha as opaque
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1F);
        switch (theme) {
            case REPORT -> g.drawString(font, seq, 0, 0, argb(alpha, title ? 0x5A2E0C : 0x3B2A1A), false);
            case TERMINAL -> g.drawString(font, seq, 0, 0, argb(alpha, 0x33FF66), false);
            case NEON -> {
                int glow = title ? Mth.hsvToRgb((t / 120F) % 1F, 0.7F, 1F) : 0x40E0FF;
                FormattedCharSequence flat = uncoloured(seq);
                for (int[] d : new int[][]{{-1, 0}, {1, 0}, {0, -1}, {0, 1}}) g.drawString(font, flat, d[0], d[1], argb(alpha * 0.31F, glow), false);
                g.drawString(font, seq, 0, 0, argb(alpha, title ? glow : 0xFFFFFF), false);
            }
            case PODIUM -> g.drawString(font, seq, 0, 0, argb(alpha, title ? 0xFFD86B : 0xFFFFFF), true);
            default -> g.drawString(font, seq, 0, 0, argb(alpha, 0xFFFFFF), true);
        }
        g.pose().popPose();
    }

    private void rank(GuiGraphics g, RankItem r, float y, float since, float t) {
        float s = 1F, rot = 0F, alpha = 1F;
        switch (theme) {
            case REPORT -> { // stamped: drops from large onto the paper, tilted
                float f = Mth.clamp(since / 6F, 0F, 1F);
                s = 1F + (1F - f) * 2F;
                alpha = f;
                rot = -0.26F;
            }
            case PODIUM -> { // zooms in with an overshoot
                float f = Mth.clamp(since / 14F, 0F, 1F);
                s = f < 0.7F ? f / 0.7F * 1.25F : 1.25F - (f - 0.7F) / 0.3F * 0.25F;
                alpha = Mth.clamp(since / 4F, 0F, 1F);
            }
            case NEON -> s = 1F + 0.05F * Mth.sin(t / 6F);
            default -> {
            }
        }
        if (s <= 0.01F) return;
        float cx = width / 2F, cy = y + r.height / 2F;
        g.pose().pushPose();
        g.pose().translate(cx, cy, 0);
        g.pose().mulPose(com.mojang.math.Axis.ZP.rotation(rot));
        g.pose().scale(s, s, 1F);
        float top = -r.height / 2F;
        if (theme == Theme.PODIUM) { // light behind the badge
            for (int i = 0; i < 8; i++) {
                g.pose().pushPose();
                g.pose().mulPose(com.mojang.math.Axis.ZP.rotation(t / 40F + i * Mth.PI / 4F));
                g.fillGradient(-3, 0, 3, (int) (r.height * 0.9F + 20), ((int) (alpha * 0x50) << 24) | 0xFFD86B, 0x00FFD86B);
                g.pose().popPose();
            }
        }
        if (r.badgeSize > 0) {
            var rl = com.questclusters.client.Textures.file(r.badge);
            int[] size = rl == null ? null : com.questclusters.client.Textures.size(rl);
            int bh = r.badgeSize, bw = size == null ? bh : Math.max(1, bh * frameWidth(rl, size) / Math.max(1, size[2]));
            ClusterRender.textureFill(g, r.badge, com.questclusters.data.ClusterStyle.MODE_STRETCH, 0, -bw / 2, (int) top, bw, bh, 1F, alpha);
            top += bh + 6;
        }
        if (length(r.name.getVisualOrderText()) > 0) {
            FormattedCharSequence seq = r.name.getVisualOrderText();
            int w = font.width(seq);
            g.pose().translate(0, top, 0);
            g.pose().scale(3F, 3F, 1F);
            int a = Math.max(4, (int) (alpha * 255)) << 24;
            if (theme == Theme.REPORT) {
                int c = a | 0xC0392B;
                g.renderOutline(-w / 2 - 3, -2, w + 6, font.lineHeight + 3, c);
                g.drawString(font, uncoloured(seq), -w / 2, 0, c, false);
            } else {
                if (theme == Theme.NEON) {
                    for (int[] d : new int[][]{{-1, 0}, {1, 0}, {0, -1}, {0, 1}}) {
                        g.drawString(font, uncoloured(seq), -w / 2 + d[0], d[1], 0x50000000 | 0xFF40FF, false);
                    }
                }
                g.drawString(font, seq, -w / 2, 0, a | (theme == Theme.TERMINAL ? 0x33FF66 : 0xFFFFFF), theme != Theme.NEON);
            }
        }
        g.pose().popPose();
    }

    private static int frameWidth(net.minecraft.resources.ResourceLocation rl, int[] size) {
        var f = com.questclusters.client.Textures.frame(rl, 0L);
        return f == null ? size[0] : Math.max(1, Math.round((f.u1() - f.u0()) * size[0]));
    }

    /** The rank came into view: confetti and a sound for the podium, a thump for the report card stamp. */
    private void reveal(RankItem r, float x, float y) {
        var sounds = minecraft == null ? null : minecraft.getSoundManager();
        var own = sound(settings.staging().rankSound());
        if (own != null && sounds != null) {
            sounds.play(new SimpleSoundInstance(own, SoundSource.MASTER, 1F, 1F, RandomSource.create(), false, 0,
                    SoundInstance.Attenuation.NONE, 0D, 0D, 0D, true));
            sounds = null; // instead of the theme's sound
        }
        if (theme == Theme.PODIUM && !settings.staging().particles().equals("none")) {
            int[] colours = {0xFFFFD86B, 0xFFFF6B9A, 0xFF6BD7FF, 0xFF8CFF6B, 0xFFFFFFFF, 0xFFC08CFF};
            for (int i = 0; i < 90; i++) {
                double a = random.nextDouble() * Math.PI * 2, v = 2 + random.nextDouble() * 5;
                confetti.add(new float[]{x, y, (float) (Math.cos(a) * v), (float) (Math.sin(a) * v - 3), colours[i % colours.length],
                        random.nextFloat() * 6F});
            }
            if (sounds != null) sounds.play(SimpleSoundInstance.forUI(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1F, 0.6F));
        } else if (theme == Theme.PODIUM && sounds != null) {
            sounds.play(SimpleSoundInstance.forUI(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1F, 0.6F));
        } else if (theme == Theme.REPORT && sounds != null) {
            sounds.play(SimpleSoundInstance.forUI(SoundEvents.ANVIL_LAND, 1.6F, 0.25F));
        }
    }

    private void backdrop(GuiGraphics g, float t) {
        switch (theme) {
            case REPORT -> g.fillGradient(0, 0, width, height, 0xFF2B1D14, 0xFF1A110B);
            case NEON -> {
                g.fillGradient(0, 0, width, height, 0xFF070818, 0xFF1A0B2E);
                stars(g, t);
            }
            case TERMINAL -> g.fill(0, 0, width, height, 0xFF050A06);
            case PODIUM -> {
                g.fillGradient(0, 0, width, height, 0xFF120818, 0xFF000000);
                int w = Math.min(width, 260);
                g.fillGradient((width - w) / 2, 0, (width + w) / 2, height, 0x26FFE9A8, 0x00FFE9A8);
            }
            case JOURNEY -> {
                g.fillGradient(0, 0, width, height, 0xFF24331F, 0xFF16221A);
                terrain(g);
            }
            default -> g.fill(0, 0, width, height, 0xF0000000);
        }
        if (!settings.background().isEmpty()) {
            ClusterRender.textureFill(g, settings.background(), settings.backgroundMode(), 8, 0, 0, width, height, 1F, 1F);
        }
    }

    /** The author's particle layer, between the backdrop and the text: positions follow from the time alone. */
    private void drift(GuiGraphics g, float t) {
        String kind = settings.staging().particles();
        if (kind.equals("theme") || kind.equals("none")) return;
        int[] colours = switch (kind) {
            case "sakura" -> new int[]{0xE0FFB7CE, 0xE0FF9EBB, 0xC0FFD9E5};
            case "snow" -> new int[]{0xD0FFFFFF, 0x90E8F4FF};
            case "embers" -> new int[]{0xE0FF9A3C, 0xC0FF5A1F, 0xA0FFD27A};
            default -> new int[]{0xE0FFD86B, 0xE0FF6B9A, 0xE06BD7FF, 0xE08CFF6B, 0xE0C08CFF};
        };
        boolean rising = kind.equals("embers");
        Random r = new Random(11L);
        int span = height + 20;
        for (int i = 0; i < 70; i++) {
            float fall = 0.3F + r.nextFloat() * 0.8F, phase = r.nextFloat() * 6.28F;
            float along = (r.nextFloat() * span + t * fall) % span;
            float y = rising ? span - along - 10 : along - 10;
            float x = r.nextFloat() * width + Mth.sin(t / 18F + phase) * 10F;
            g.pose().pushPose();
            g.pose().translate(x, y, 0F);
            if (!kind.equals("snow") && !rising) g.pose().mulPose(com.mojang.math.Axis.ZP.rotation(phase + t / 14F));
            int w = kind.equals("snow") || rising ? 1 + i % 2 : 3;
            g.fill(-w / 2, -1, -w / 2 + w, kind.equals("snow") || rising ? -1 + w : 1, colours[i % colours.length]);
            g.pose().popPose();
        }
    }

    /** Three layers of stars, the far ones moving slower with the scroll. */
    private void stars(GuiGraphics g, float t) {
        Random r = new Random(42L);
        for (int i = 0; i < 160; i++) {
            int layer = 1 + i % 3;
            float x = r.nextFloat() * width;
            float y = ((r.nextFloat() * height * 2 - scroll * layer * 0.25F) % height + height) % height;
            float tw = 0.5F + 0.5F * Mth.sin(t / (8F + r.nextFloat() * 10F) + i);
            int a = (int) ((0.25F + 0.25F * layer) * tw * 255);
            int s = layer == 3 && i % 7 == 0 ? 2 : 1;
            g.fill((int) x, (int) y, (int) x + s, (int) y + s, (a << 24) | (i % 5 == 0 ? 0xFFB0F0 : 0xDDEEFF));
        }
    }

    private void paper(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x + 4, y + 4, x + w + 4, y + h + 4, 0x60000000);
        g.fill(x, y, x + w, y + h, 0xFFF3E9D2);
        g.renderOutline(x, y, w, h, 0xFF8B6F47);
        g.renderOutline(x + 3, y + 3, w - 6, h - 6, 0x608B6F47);
        for (int ly = y + 30; ly < y + h - 10; ly += 12) {
            if (ly > -2 && ly < height + 2) g.fill(x + 8, ly, x + w - 8, ly + 1, 0x18503820);
        }
    }

    /** Edge fades for the scrollers, scanlines for the terminal. */
    private void overlay(GuiGraphics g, float t) {
        if (theme == Theme.TERMINAL) {
            for (int y = 0; y < height; y += 3) g.fill(0, y, width, y + 1, 0x40000000);
            int band = (int) ((t * 2) % (height + 60)) - 30;
            g.fillGradient(0, band, width, band + 30, 0x0000FF66, 0x1000FF66);
        }
        int edge = theme == Theme.REPORT ? 0xFF1A110B : theme == Theme.NEON ? 0xFF070818
                : theme == Theme.JOURNEY ? 0xFF1B281C : 0xFF000000;
        g.fillGradient(0, 0, width, 40, edge, edge & 0x00FFFFFF);
        g.fillGradient(0, height - 40, width, height, edge & 0x00FFFFFF, theme == Theme.NEON ? 0xFF1A0B2E : edge);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_SPACE) {
            fast = true;
            return true;
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            showSummary();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean keyReleased(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_SPACE) fast = false;
        return super.keyReleased(key, scan, mods);
    }

    @Override
    public boolean mouseClicked(double x, double y, int b) {
        fast = true;
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int b) {
        fast = false;
        return true;
    }

    //? if neoforge {
    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
    //?} else {
    /*@Override
    public boolean mouseScrolled(double x, double y, double dy) {
    *///?}
        if (card >= 0) { // back to reading; Enter brings the card back
            card = -1;
            cardDismissed = true;
        }
        age = Math.max(age, OPENING);
        scroll = Math.max(-height * 0.6F, Math.min(contentHeight, scroll - (float) dy * 20F));
        RankItem rank = rankItem();
        if (rank != null && scroll > top(rank) + rank.height / 2F - height * 0.55F) { // scrolled past: no more suspense
            held = suspense + APPLAUSE;
            show(rank);
        }
        return true;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(previous);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
