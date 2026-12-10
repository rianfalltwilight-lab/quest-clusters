package com.questclusters.client.gui;

import com.questclusters.client.ClientScoring;
import com.questclusters.compat.RawIcon;
import com.questclusters.data.ClusterStyle;
import com.questclusters.data.ScoreCalc;
import com.questclusters.data.SettlementSettings;
import com.questclusters.platform.Rl;
import dev.ftb.mods.ftblibrary.icon.Icon;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.quest.Quest;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import org.lwjgl.glfw.GLFW;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * Settlement page 2.0: a cinematic end-of-journey showcase with 10 distinct visual themes, ambient particle presets,
 * customizable rank-reveal climax effects, quest-icon milestone cards, and an ornate closing certificate with
 * interactive fireworks/confetti encore and clean souvenir screenshot capture.
 * <p>
 * Built-in themes: {@code credits}, {@code report}, {@code neon}, {@code terminal}, {@code podium}, {@code journey},
 * {@code arcade} (rhythm/arcade result), {@code grimoire} (arcane alchemy seal), {@code telemetry} (industrial HUD)
 * and {@code retro} (16-bit RPG chronicle).
 * <p>
 * Controls: Space / mouse held = faster scroll, wheel = move, Enter = jump to certificate, C = encore fireworks on
 * certificate, P = save clean certificate screenshot, Esc = close.
 */
public class SettlementScreen extends Screen {
    private static final float SPEED = 0.5F; // px per tick
    /** Ticks: the title alone, between two parts arriving, counting the total, before and after the rank, before the card. */
    private static final int OPENING = 40, STAGGER = 4, COUNT = 44, APPLAUSE = 32, CURTAIN = 60;
    private static final String SCRAMBLE = "0179AFX#<>+:=*";

    private final Screen previous;
    private final SettlementSettings override;
    private final List<Item> items = new ArrayList<>();
    private final List<Trophy> trophies = new ArrayList<>();
    private final SettlementFx.Stage stage = new SettlementFx.Stage();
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
    private String dateStamp = "";
    private int suspense = 20; // ticks, the author's choice
    private SimpleSoundInstance music;
    private int lastCountTickSound = -1;

    // Interactive summary certificate hitboxes & clean screenshot state
    private final int[] encoreBtn = new int[4];
    private final int[] shotBtn = new int[4];
    private final List<int[]> trophyBoxes = new ArrayList<>();
    private int cleanShotCountdown;
    private Component savedToast;
    private int savedToastTicks;

    private enum Theme {
        CREDITS, REPORT, NEON, TERMINAL, PODIUM, JOURNEY, ARCADE, GRIMOIRE, TELEMETRY, RETRO
    }

    private record Trophy(Icon icon, Component title, int score) {
    }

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
        final Icon leadIcon;

        Text(FormattedCharSequence text, float scale, int height, int gap, boolean title, Icon leadIcon) {
            this.text = text;
            this.scale = scale;
            this.height = height;
            this.gap = gap;
            this.title = title;
            this.leadIcon = leadIcon == null ? Icon.empty() : leadIcon;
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

    /** Report card row: optional quest icon + text on the left, points on the right. */
    private static final class Row extends Item {
        final FormattedCharSequence left;
        final Component right;
        final Icon icon;

        Row(FormattedCharSequence left, Component right, Icon icon, int height, int gap) {
            this.left = left;
            this.right = right;
            this.icon = icon == null ? Icon.empty() : icon;
            this.height = height;
            this.gap = gap;
        }

        String plain() {
            return SettlementScreen.plain(left) + " " + right.getString();
        }
    }

    /** Styled milestone card used by the 4 rich showcase themes (Arcade, Grimoire, Telemetry, Retro). */
    private static final class CardItem extends Item {
        final int index;
        final Component chapterTitle;
        final Icon icon;
        final List<FormattedCharSequence> lines;
        final Component pts;
        final int score;
        final String plain;

        CardItem(int index, Component chapterTitle, Icon icon, List<FormattedCharSequence> lines,
                 Component pts, int score, String plain, int height, int gap) {
            this.index = index;
            this.chapterTitle = chapterTitle;
            this.icon = icon == null ? Icon.empty() : icon;
            this.lines = lines;
            this.pts = pts;
            this.score = score;
            this.plain = plain;
            this.height = height;
            this.gap = gap;
            this.node = true;
        }

        String plain() {
            return plain;
        }
    }

    /** The total; counts up with exponential ease-out once in view. */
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

    /** Journey map: a node as a stop on the route, with optional quest icon badge. */
    private static final class Stop extends Item {
        final List<FormattedCharSequence> lines;
        final FormattedCharSequence chapter;
        final Component pts;
        final Icon icon;
        final int score;
        final boolean left;
        final String plain;

        Stop(List<FormattedCharSequence> lines, FormattedCharSequence chapter, Component pts, Icon icon, int score,
             boolean left, String plain, int height, int gap) {
            this.lines = lines;
            this.chapter = chapter;
            this.pts = pts;
            this.icon = icon == null ? Icon.empty() : icon;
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

    /** A chapter's score as a themed bar that fills up. */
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
        trophies.clear();
        stage.clear();
        settings = override != null ? override : ClientScoring.settings();
        SettlementSettings s = settings;
        suspense = Math.round(s.staging().suspense() * 20F);
        theme = Theme.values()[Math.max(0, SettlementSettings.THEMES.indexOf(s.theme()))];
        boolean useIcons = s.staging().showIcons();
        ScoreCalc.Result r = ClientScoring.myResult();
        result = r;
        reached = null;
        age = nextReveal = nodesShown = held = ended = 0;
        card = -1;
        cardDismissed = false;
        lastCountTickSound = -1;
        cleanShotCountdown = 0;
        savedToastTicks = 0;
        dateStamp = LocalDate.now().toString();
        int wrap = contentWidth() - 20;

        line(s.title(), 2F, 24, wrap, true, Icon.empty());
        items.forEach(i -> {
            i.opening = true;
            i.shown = 0;
        });
        var td = ClientQuestFile.INSTANCE != null ? ClientQuestFile.INSTANCE.selfTeamData : null;
        Component team = null;
        var teams = dev.ftb.mods.ftbteams.api.FTBTeamsAPI.api();
        if (teams.isClientManagerLoaded() && teams.getClientManager().selfTeam() != null) {
            team = teams.getClientManager().selfTeam().getName();
        } else if (td != null) {
            team = Component.literal(td.getName());
        }
        teamName = team;
        if (team != null) add(team.copy().withStyle(ChatFormatting.GRAY), 1F, 24, wrap, false, Icon.empty());
        for (String l : s.intro()) line(l, 1F, 6, wrap, false, Icon.empty());
        if (!s.intro().isEmpty()) gap(18);

        int stops = 0;
        int cardIdx = 1;
        Object lastChapter = null;
        List<Trophy> candidates = new ArrayList<>();
        for (ScoreCalc.Node n : r.nodes()) {
            Quest quest = ClientQuestFile.INSTANCE != null ? ClientQuestFile.INSTANCE.getQuest(n.questId()) : null;
            Icon qIcon = useIcons && quest != null ? usableIcon(quest.getIcon()) : Icon.empty();
            if (!qIcon.isEmpty()) {
                candidates.add(new Trophy(qIcon, ClusterText.text(n.text()), n.score()));
            }
            Component pts = n.score() == 0 ? null : Component.translatable("quest_clusters.settlement.points", (n.score() > 0 ? "+" : "") + n.score())
                    .withStyle(n.score() > 0 ? ChatFormatting.GREEN : ChatFormatting.RED);
            int first = items.size();

            if (theme == Theme.JOURNEY && SettlementSettings.ImageLine.parse(n.text()) == null) {
                var chapter = quest == null ? null : quest.getChapter();
                FormattedCharSequence sign = null;
                if (chapter != null && chapter != lastChapter) {
                    lastChapter = chapter;
                    sign = font.split(chapter.getTitle(), textWidth()).get(0);
                }
                Component text = ClusterText.text(n.text());
                List<FormattedCharSequence> split = font.split(text, textWidth());
                int h = split.size() * font.lineHeight + (sign == null ? 0 : font.lineHeight + 2) + (pts == null ? 0 : font.lineHeight + 2);
                Stop stop = new Stop(split, sign, pts, qIcon, n.score(), stops++ % 2 == 0,
                        text.getString() + (pts == null ? "" : " " + pts.getString()), Math.max(32, h + 8), 10);
                stop.node = true;
                items.add(stop);
                continue;
            }
            if (theme == Theme.REPORT && SettlementSettings.ImageLine.parse(n.text()) == null) {
                int right = pts == null ? 0 : font.width(pts) + 12;
                int iconPad = qIcon.isEmpty() ? 0 : 14;
                List<FormattedCharSequence> split = font.split(style(ClusterText.text(n.text())), Math.max(20, wrap - right - iconPad));
                for (int i = 0; i < split.size(); i++) {
                    boolean last = i == split.size() - 1;
                    items.add(new Row(split.get(i), last && pts != null ? pts : Component.empty(),
                            i == 0 ? qIcon : Icon.empty(), Math.max(font.lineHeight, i == 0 && !qIcon.isEmpty() ? 12 : font.lineHeight), last ? 6 : 1));
                }
                if (items.size() > first) items.get(first).node = true;
                continue;
            }
            if (isCardTheme() && SettlementSettings.ImageLine.parse(n.text()) == null) {
                var ch = quest == null ? null : quest.getChapter();
                Component chName = ch != null ? ch.getTitle() : Component.empty();
                Component text = style(ClusterText.text(n.text()));
                int rightReserve = pts == null ? 10 : font.width(pts) + 22;
                int textAvail = Math.max(40, wrap - 38 - rightReserve);
                List<FormattedCharSequence> split = font.split(text, textAvail);
                int headerExtra = (theme == Theme.TELEMETRY || !chName.getString().isEmpty()) ? 9 : 0;
                int cardH = Math.max(30, split.size() * font.lineHeight + headerExtra + 12);
                items.add(new CardItem(cardIdx++, chName, qIcon, split, pts, n.score(), text.getString(), cardH, 8));
                continue;
            }
            line(n.text(), 1.2F, 2, wrap, false, qIcon);
            if (items.size() > first) items.get(first).node = true;
            if (pts != null) {
                int at = items.size();
                add(pts, 0.9F, 10, wrap, false, Icon.empty());
                items.get(at).points = true;
            } else {
                gap(10);
            }
        }
        // Also collect scored quests without node texts if trophies are still sparse
        if (useIcons && candidates.size() < 8 && ClientQuestFile.INSTANCE != null && ClientQuestFile.INSTANCE.selfTeamData != null) {
            var selfTd = ClientQuestFile.INSTANCE.selfTeamData;
            ClientScoring.entries().forEach((qid, entry) -> {
                if (entry.score() > 0 && !entry.isNode()) {
                    Quest q = ClientQuestFile.INSTANCE.getQuest(qid);
                    if (q != null && selfTd.isCompleted(q)) {
                        Icon ic = usableIcon(q.getIcon());
                        if (!ic.isEmpty()) candidates.add(new Trophy(ic, q.getTitle(), entry.score()));
                    }
                }
            });
        }
        candidates.sort(Comparator.comparingInt(Trophy::score).reversed());
        for (int i = 0; i < Math.min(8, candidates.size()); i++) {
            trophies.add(candidates.get(i));
        }

        if (r.nodes().isEmpty()) {
            add(Component.translatable("quest_clusters.settlement.no_nodes").withStyle(ChatFormatting.DARK_GRAY), 1F, 10, wrap, false, Icon.empty());
        }
        gap(20);

        if (!r.perChapter().isEmpty()) {
            add(Component.translatable("quest_clusters.settlement.chapters").withStyle(ChatFormatting.GOLD), 1.1F, 8, wrap, false, Icon.empty());
            r.perChapter().forEach((chapterId, v) -> {
                var ch = ClientQuestFile.INSTANCE != null ? ClientQuestFile.INSTANCE.getChapter(chapterId) : null;
                Component name = ch != null ? ch.getTitle() : Component.literal("?");
                if (s.showMax() && v[1] > 0) {
                    items.add(new Bar(style(name), v[0], v[1], Component.translatable("quest_clusters.settlement.chapter_line",
                            name, v[0], v[1]), font.lineHeight + 8, 6));
                } else {
                    add(s.showMax() ? Component.translatable("quest_clusters.settlement.chapter_line", name, v[0], v[1])
                            : Component.translatable("quest_clusters.settlement.chapter_line_nomax", name, v[0]), 1F, 3, wrap, false, Icon.empty());
                }
            });
            gap(20);
        }

        items.add(new Total(r.total(), r.max(), r.percent(), s.showMax(), (int) (font.lineHeight * 1.4F), 10));
        SettlementSettings.Rank rank = s.showMax() && r.max() > 0 ? s.rankOf(r.percent()) : null;
        if (rank != null && (!rank.name().isEmpty() || !rank.image().isEmpty())) {
            add(Component.translatable("quest_clusters.settlement.rank"), 1F, 4, wrap, false, Icon.empty());
            int badge = rank.image().isEmpty() ? 0 : rank.size();
            int h = badge + (rank.name().isEmpty() ? 0 : (int) (font.lineHeight * 3F) + (badge > 0 ? 6 : 0)) + (theme == Theme.RETRO ? 10 : 0);
            items.add(new RankItem(style(ClusterText.text(rank.name())), rank.image(), badge, h, 24));
            reached = rank;
        }
        for (String l : s.outro()) line(l, 1F, 6, wrap, false, Icon.empty());

        contentHeight = 0;
        for (Item i : items) contentHeight += i.height + i.gap;
        scroll = -height * 0.4F;
        startMusic();
    }

    private boolean isCardTheme() {
        return theme == Theme.ARCADE || theme == Theme.GRIMOIRE || theme == Theme.TELEMETRY || theme == Theme.RETRO;
    }

    private static Icon usableIcon(Icon ic) {
        return ic != null && !ic.isEmpty() && !(ic instanceof RawIcon) ? ic : Icon.empty();
    }

    private float suspenseCharge() {
        if (rankRevealed() || held <= 0 || suspense <= 0) return 0F;
        return Mth.clamp(held / (float) suspense, 0F, 1F);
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

    /** The route between the stops that have arrived, each leg growing towards its new stop. */
    private void route(GuiGraphics g, float t) {
        float y = -scroll, fromX = width / 2F, fromY = Float.NaN;
        for (Item item : items) {
            if (item instanceof Stop stop) {
                if (stop.shown < 0) return;
                float x = markerX(stop), cy = y + stop.height / 2F;
                if (!Float.isNaN(fromY)) {
                    float grown = ease(Mth.clamp((t - stop.shown) / 12F, 0F, 1F));
                    int dashes = Math.max(1, (int) (Math.hypot(x - fromX, cy - fromY) / 7F));
                    for (int i = 0; i <= dashes * grown; i++) {
                        float f = i / (float) dashes;
                        int px = Math.round(Mth.lerp(f * f * (3F - 2F * f), fromX, x)), py = Math.round(Mth.lerp(f, fromY, cy));
                        if (py > -4 && py < height + 4) g.fill(px - 1, py - 1, px + 2, py + 2, 0xC8E8D9A8);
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
        float f = Mth.clamp((since - 8F) / 8F, 0F, 1F);
        if (f > 0F) {
            g.pose().pushPose();
            pop(g, x, cy, f < 0.7F ? f / 0.7F * 1.3F : 1.3F - (f - 0.7F) / 0.3F * 0.3F);
            int colour = stop.score > 0 ? 0xFF7BD66A : stop.score < 0 ? 0xFFE06A5A : 0xFFE8D9A8;
            if (!stop.icon.isEmpty()) {
                diamond(g, (int) x, (int) cy, 10, 0xFF2A2418);
                diamond(g, (int) x, (int) cy, 8, colour);
                drawIconSafe(g, stop.icon, Math.round(x) - 6, Math.round(cy) - 6, 12);
            } else {
                diamond(g, (int) x, (int) cy, 7, 0xFF2A2418);
                diamond(g, (int) x, (int) cy, 5, colour);
            }
            g.pose().popPose();
        }
        int padOut = stop.icon.isEmpty() ? 14 : 17;
        int textY = (int) (cy - (stop.height - 8) / 2F);
        if (stop.chapter != null) {
            beside(g, stop, stop.chapter, x, textY, padOut, alpha, 0xE8D9A8);
            textY += font.lineHeight + 2;
        }
        for (FormattedCharSequence line : stop.lines) {
            beside(g, stop, line, x, textY, padOut, alpha, 0xFFFFFF);
            textY += font.lineHeight;
        }
        if (stop.pts != null) beside(g, stop, stop.pts.getVisualOrderText(), x, textY + 2, padOut, alpha, 0xFFFFFF);
    }

    private void beside(GuiGraphics g, Stop stop, FormattedCharSequence seq, float markerX, int y, int padOut, float alpha, int rgb) {
        if (alpha < 0.05F) return;
        float x = stop.left ? markerX - padOut - font.width(seq) : markerX + padOut;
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
        return Math.min(width - 36, switch (theme) {
            case JOURNEY -> 420;
            case ARCADE, TELEMETRY -> 396;
            case REPORT, GRIMOIRE, RETRO -> 380;
            default -> 360;
        });
    }

    /** An author line: an image ({image:…}) or text. */
    private void line(String raw, float scale, int gap, int wrap, boolean title, Icon leadIcon) {
        SettlementSettings.ImageLine img = SettlementSettings.ImageLine.parse(raw);
        if (img == null) {
            add(ClusterText.text(raw), scale, gap, wrap, title, leadIcon);
            return;
        }
        int w = img.width(), h = img.height();
        var rl = com.questclusters.client.Textures.file(img.texture());
        int[] size = rl == null ? null : com.questclusters.client.Textures.size(rl);
        int tw = size == null ? 64 : frameWidth(rl, size), th = size == null ? 64 : size[2];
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
        return (theme == Theme.TERMINAL || theme == Theme.TELEMETRY)
                ? c.copy().withStyle(st -> st.withFont(Rl.of("minecraft", "uniform"))) : c;
    }

    private void add(Component c, float scale, int gap, int wrap, boolean title, Icon leadIcon) {
        int iconReserve = leadIcon != null && !leadIcon.isEmpty() ? 18 : 0;
        List<FormattedCharSequence> split = font.split(style(c), Math.max(20, (int) ((wrap - iconReserve) / scale)));
        for (int i = 0; i < split.size(); i++) {
            Icon ic = i == 0 ? leadIcon : Icon.empty();
            int lh = Math.max((int) (font.lineHeight * scale), !ic.isEmpty() ? 14 : 0);
            items.add(new Text(split.get(i), scale, lh, i == split.size() - 1 ? gap : 1, title, ic));
        }
    }

    private void gap(int px) {
        items.add(new Text(FormattedCharSequence.EMPTY, 1F, font.lineHeight, px, false, Icon.empty()));
    }

    @Override
    public void tick() {
        age++;
        if (savedToastTicks > 0) savedToastTicks--;
        boolean ambientFw = settings.staging().particles().equals("fireworks");
        stage.tick(width, height, ambientFw, age);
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
                if (total != null && total.shown >= 0) {
                    int elapsed = age - total.shown;
                    if (elapsed < COUNT && !fast && elapsed % 4 == 0 && elapsed != lastCountTickSound && minecraft != null) {
                        lastCountTickSound = elapsed;
                        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(),
                                1.35F + 0.5F * (elapsed / (float) COUNT), 0.14F));
                    }
                    if (elapsed >= COUNT || fast) {
                        held += fast ? 4 : 1;
                        if (held >= suspense) show(rank);
                    }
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
                boolean empty = item instanceof Text tx && length(tx.text) == 0;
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
        if (item instanceof RankItem r) {
            reveal(r, width / 2F, -scroll + top(item) + item.height / 2F);
        } else if (item.node && !fast && minecraft != null) {
            net.minecraft.sounds.SoundEvent snd = switch (theme) {
                case GRIMOIRE -> SoundEvents.AMETHYST_BLOCK_CHIME;
                case TELEMETRY, TERMINAL -> SoundEvents.UI_BUTTON_CLICK.value();
                default -> SoundEvents.EXPERIENCE_ORB_PICKUP;
            };
            float pitch = Math.min(1.65F, 0.85F + 0.055F * nodesShown++);
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(snd, pitch, theme == Theme.GRIMOIRE ? 0.45F : 0.2F));
        }
    }

    private float top(Item item) {
        float y = 0F;
        for (Item i : items) {
            if (i == item) break;
            y += i.height + i.gap;
        }
        return y;
    }

    private RankItem rankItem() {
        for (Item i : items) if (i instanceof RankItem r) return r;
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

    /** Triggers an interactive encore burst of fireworks & 3D confetti (also callable by self-tests). */
    public void triggerCelebrationBurst() {
        stage.celebrateAt(width * 0.5F, height * 0.42F, false);
    }

    // ------------------------------------------------------------------ self-test inspection hooks

    public int lineCount() {
        return items.size();
    }

    public int shownCount() {
        return (int) items.stream().filter(i -> i.shown >= 0).count();
    }

    public int stopCount() {
        return (int) items.stream().filter(i -> i instanceof Stop).count();
    }

    public int cardCount() {
        return (int) items.stream().filter(i -> i instanceof CardItem).count();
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
                if (i instanceof RankItem r) reveal(r, width / 2F, height / 2F);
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

    private static FormattedCharSequence prefix(FormattedCharSequence seq, int n) {
        return sink -> {
            int[] c = {0};
            return seq.accept((i, st, cp) -> c[0]++ < n && sink.accept(i, st, cp));
        };
    }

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
        float charge = suspenseCharge();
        boolean cleanFrame = cleanShotCountdown > 0;

        float sx = stage.shakeX(partialTick), sy = stage.shakeY(partialTick);
        boolean shaking = sx != 0F || sy != 0F;
        if (shaking) {
            g.pose().pushPose();
            g.pose().translate(sx, sy, 0F);
        }

        backdrop(g, t, charge);
        drift(g, t);
        stage.renderBehindForeground(g, width, height, t);

        float y = -scroll;
        int cw = contentWidth(), left = (width - cw) / 2;
        if (theme == Theme.REPORT) paper(g, left - 10, (int) y - 20, cw + 20, contentHeight + 40);
        if (theme == Theme.JOURNEY) route(g, t);

        int typing = -1;
        float typingX = 0, typingY = 0;
        for (Item item : items) {
            if (item.shown >= 0 && y + item.height > -48 && y < height + 48) {
                float since = Math.max(0F, t - item.shown);
                float in = theme == Theme.TERMINAL || item instanceof RankItem ? 1F : ease(Mth.clamp(since / 9F, 0F, 1F));
                float slide = 0F;
                if (!item.opening && !item.points && !(item instanceof Stop) && !(item instanceof RankItem)) {
                    if (theme == Theme.ARCADE && item instanceof CardItem) {
                        // high-energy slide-in from the right with slight elastic settle
                        slide = (1F - easeBack(Mth.clamp(since / 10F, 0F, 1F))) * 46F;
                    } else {
                        slide = (in - 1F) * 24F;
                    }
                }
                g.pose().pushPose();
                g.pose().translate(slide, 0F, 0F);
                if (item.opening) pop(g, width / 2F, y + item.height / 2F, 1F + 0.5F * (1F - ease(Mth.clamp(t / 12F, 0F, 1F))));
                if (item.points) pop(g, width / 2F, y + item.height / 2F, 1F + 0.8F * (1F - in));
                float alpha = item.opening ? Mth.clamp(t / 12F, 0F, 1F) : in;

                if (item instanceof Text tx) {
                    FormattedCharSequence seq = tx.text;
                    int iconW = tx.leadIcon.isEmpty() ? 0 : 16;
                    if (theme == Theme.TERMINAL) {
                        int len = length(seq), n = Mth.floor(since * 2.5F);
                        if (n < len) {
                            seq = prefix(seq, n);
                            typing = 1;
                        }
                        int w = (int) (font.width(seq) * tx.scale);
                        int fullW = (int) (font.width(tx.text) * tx.scale) + iconW;
                        float x = (width - fullW) / 2F;
                        if (iconW > 0 && alpha > 0.15F) {
                            drawIconSafe(g, tx.leadIcon, Math.round(x), Math.round(y + (tx.height - 13) / 2F), 13);
                        }
                        text(g, seq, x + iconW, y + (tx.height - font.lineHeight * tx.scale) / 2F, tx.scale, tx.title, t, alpha);
                        if (typing == 1) {
                            typing = 0;
                            typingX = x + iconW + w;
                            typingY = y;
                        }
                    } else {
                        int w = (int) (font.width(seq) * tx.scale);
                        float x = (width - (w + iconW)) / 2F;
                        if (iconW > 0 && alpha > 0.15F) {
                            drawIconSafe(g, tx.leadIcon, Math.round(x), Math.round(y + (tx.height - 13) / 2F), 13);
                        }
                        text(g, seq, x + iconW, y + (tx.height - font.lineHeight * tx.scale) / 2F, tx.scale, tx.title, t, alpha);
                    }
                } else if (item instanceof Image im) {
                    int x = im.image.align() == SettlementSettings.ImageLine.LEFT ? left
                            : im.image.align() == SettlementSettings.ImageLine.RIGHT ? left + cw - im.w : (width - im.w) / 2;
                    ClusterRender.textureFill(g, im.image.texture(), ClusterStyle.MODE_STRETCH, 0,
                            x, (int) y, im.w, im.height, 1F, alpha);
                } else if (item instanceof Row row) {
                    int ix = left + 4;
                    if (!row.icon.isEmpty() && alpha > 0.15F) {
                        drawIconSafe(g, row.icon, ix, Math.round(y), 11);
                        ix += 14;
                    }
                    text(g, row.left, ix, y, 1F, false, t, alpha);
                    int rw = font.width(row.right);
                    if (rw > 0) {
                        int lw = font.width(row.left);
                        for (int dx = ix + 4 + lw; dx < left + cw - rw - 8; dx += 4) {
                            g.fill(dx, (int) y + 7, dx + 1, (int) y + 8, 0x60503820);
                        }
                        if (alpha > 0.05F) g.drawString(font, row.right, left + cw - rw - 4, (int) y, argb(alpha, 0x3B2A1A), false);
                    }
                } else if (item instanceof CardItem ci) {
                    drawMilestoneCard(g, ci, left + 6, y, cw - 12, since, t, alpha);
                } else if (item instanceof Total tot) {
                    float f = easeExpo(Mth.clamp(since / COUNT, 0F, 1F));
                    FormattedCharSequence seq = style(tot.text(f)).getVisualOrderText();
                    boolean glowTitle = theme == Theme.NEON || theme == Theme.ARCADE;
                    text(g, seq, (width - font.width(seq) * 1.4F) / 2F, y, 1.4F, glowTitle, t, alpha);
                } else if (item instanceof Stop st) {
                    stop(g, st, y, since, t, alpha);
                } else if (item instanceof Bar b) {
                    bar(g, b, left + 20, y, cw - 40, since, t, alpha);
                } else if (item instanceof RankItem ri) {
                    rank(g, ri, y, since, t);
                }
                g.pose().popPose();
            }
            y += item.height + item.gap;
        }
        if (typing == 0 && card < 0 && (age / 8) % 2 == 0) {
            g.fill((int) typingX + 1, (int) typingY, (int) typingX + 6, (int) typingY + 8, 0xFF33FF66);
        }
        overlay(g, t, charge);
        if (card >= 0) summary(g, mouseX, mouseY, t, cleanFrame);
        stage.renderOverAll(g, width, height, partialTick);

        if (shaking) {
            g.pose().popPose();
        }

        if (!cleanFrame) {
            drawHudHintsAndToast(g, mouseX, mouseY);
        } else if (--cleanShotCountdown == 0 && minecraft != null) {
            Screenshot.grab(minecraft.gameDirectory, minecraft.getMainRenderTarget(), msg -> {
                savedToast = msg;
                savedToastTicks = 80;
            });
        }
    }

    private void drawHudHintsAndToast(GuiGraphics g, int mouseX, int mouseY) {
        if (savedToastTicks > 0 && savedToast != null) {
            int ta = Math.min(240, savedToastTicks * 12);
            int tw = font.width(savedToast) + 16;
            int tx = (width - tw) / 2, ty = height - 22;
            g.pose().pushPose();
            g.pose().translate(0F, 0F, 350F);
            g.fill(tx, ty, tx + tw, ty + 15, (ta * 3 / 4 << 24) | 0x10141C);
            g.renderOutline(tx, ty, tw, 15, (ta << 24) | (accent() & 0xFFFFFF));
            g.drawCenteredString(font, savedToast, width / 2, ty + 4, (ta << 24) | 0xFFFFFF);
            g.pose().popPose();
            return;
        }
        int alpha = age < 85 ? 0xC0 : Math.max(0, 0xC0 - (age - 85) * 8);
        if (alpha > 8 && card < 0) {
            g.fill(0, height - 16, width, height, (alpha / 2) << 24);
            g.drawCenteredString(font, Component.translatable("quest_clusters.settlement.hint"), width / 2, height - 12,
                    (alpha << 24) | 0xAAAAAA);
        }
    }

    /** Rich milestone node cards tailored to each of the 4 new showcase themes. */
    private void drawMilestoneCard(GuiGraphics g, CardItem ci, int x, float fy, int w, float since, float t, float alpha) {
        int y = Math.round(fy), h = ci.height;
        int acc = accent();
        switch (theme) {
            case ARCADE -> {
                int stripe = ci.index % 2 == 0 ? 0xFF2E93 : 0x00F0FF;
                g.fill(x, y, x + w, y + h, argb(alpha * 0.72F, 0x130D2E));
                g.fill(x, y, x + 4, y + h, argb(alpha, stripe));
                g.fill(x + 4, y, x + w, y + 1, argb(alpha * 0.45F, stripe));
                g.fill(x + 4, y + h - 1, x + w, y + h, argb(alpha * 0.25F, 0xFFFFFF));
                // Icon slot
                int is = 18, ix = x + 10, iy = y + (h - is) / 2;
                g.fill(ix - 2, iy - 2, ix + is + 2, iy + is + 2, argb(alpha * 0.5F, 0x070416));
                g.renderOutline(ix - 2, iy - 2, is + 4, is + 4, argb(alpha * 0.7F, stripe));
                if (!ci.icon.isEmpty() && alpha > 0.15F) {
                    drawIconSafe(g, ci.icon, ix, iy, is);
                } else {
                    diamond(g, ix + is / 2, iy + is / 2, 5, argb(alpha, stripe));
                }
                int tx = ix + is + 9;
                int ty = y + 5;
                String tag = String.format("STAGE #%02d", ci.index);
                g.drawString(font, tag, tx, ty, argb(alpha * 0.85F, stripe), false);
                if (!ci.chapterTitle.getString().isEmpty()) {
                    g.drawString(font, " · " + ci.chapterTitle.getString(), tx + font.width(tag), ty, argb(alpha * 0.55F, 0xD0C8FF), false);
                }
                ty += 10;
                for (FormattedCharSequence line : ci.lines) {
                    g.drawString(font, line, tx, ty, argb(alpha, 0xFFFFFF), true);
                    ty += font.lineHeight;
                }
            }
            case GRIMOIRE -> {
                g.fill(x, y, x + w, y + h, argb(alpha * 0.68F, 0x1A1028));
                g.renderOutline(x, y, w, h, argb(alpha * 0.75F, 0xD4AF5A));
                g.renderOutline(x + 2, y + 2, w - 4, h - 4, argb(alpha * 0.30F, 0xB87CFF));
                diamond(g, x, y + h / 2, 3, argb(alpha, 0xFFE08A));
                diamond(g, x + w - 1, y + h / 2, 3, argb(alpha, 0xFFE08A));
                int is = 16, ix = x + 10, iy = y + (h - is) / 2;
                diamond(g, ix + is / 2, iy + is / 2, 11, argb(alpha * 0.45F, 0x3A2255));
                if (!ci.icon.isEmpty() && alpha > 0.15F) {
                    drawIconSafe(g, ci.icon, ix, iy, is);
                } else {
                    SettlementFx.sparkle(g, ix + is / 2, iy + is / 2, 4, argb(alpha, 0xFFE08A));
                }
                int tx = ix + is + 10;
                int ty = y + (ci.chapterTitle.getString().isEmpty() ? (h - ci.lines.size() * font.lineHeight) / 2 : 5);
                if (!ci.chapterTitle.getString().isEmpty()) {
                    g.drawString(font, "✦ " + ci.chapterTitle.getString(), tx, ty, argb(alpha * 0.75F, 0xE6C16A), false);
                    ty += 10;
                }
                for (FormattedCharSequence line : ci.lines) {
                    g.drawString(font, line, tx, ty, argb(alpha, 0xFFF6E5), true);
                    ty += font.lineHeight;
                }
            }
            case TELEMETRY -> {
                int revealW = Math.max(8, Math.round(w * ease(Mth.clamp(since / 10F, 0F, 1F))));
                g.fill(x, y, x + revealW, y + h, argb(alpha * 0.78F, 0x071822));
                g.fill(x, y, x + revealW, y + 10, argb(alpha * 0.55F, 0x0E2F40));
                SettlementFx.hudCorners(g, x, y, w, h, 6, argb(alpha * 0.9F, acc));
                // Status LED
                int led = ci.score < 0 ? 0xFF5A4E : ((((int) (t / 10F) + ci.index) % 2 == 0) ? 0x45FFB8 : 0x24B880);
                g.fill(x + w - 9, y + 3, x + w - 5, y + 7, argb(alpha, led));
                String head = String.format("[NODE-%02d%s]", ci.index,
                        ci.chapterTitle.getString().isEmpty() ? "" : " // " + ci.chapterTitle.getString());
                g.drawString(font, style(Component.literal(head)), x + 6, y + 1, argb(alpha * 0.85F, 0x6BE8FF), false);
                int is = 16, ix = x + 8, iy = y + 12 + Math.max(0, (h - 14 - is) / 2);
                g.renderOutline(ix - 1, iy - 1, is + 2, is + 2, argb(alpha * 0.45F, 0x38E8FF));
                if (!ci.icon.isEmpty() && alpha > 0.15F) {
                    drawIconSafe(g, ci.icon, ix, iy, is);
                }
                int tx = ix + (ci.icon.isEmpty() ? 2 : is + 8);
                int ty = y + 13;
                for (FormattedCharSequence line : ci.lines) {
                    g.drawString(font, line, tx, ty, argb(alpha, 0xE6FAFF), false);
                    ty += font.lineHeight;
                }
            }
            case RETRO -> {
                g.fill(x + 2, y + 2, x + w + 2, y + h + 2, argb(alpha * 0.65F, 0x000000));
                g.fill(x, y, x + w, y + h, argb(alpha * 0.90F, 0x101A42));
                g.renderOutline(x, y, w, h, argb(alpha, 0xFFFFFF));
                g.renderOutline(x + 2, y + 2, w - 4, h - 4, argb(alpha * 0.7F, 0x6E9BFF));
                int is = 16, ix = x + 8, iy = y + (h - is) / 2;
                g.fill(ix - 2, iy - 2, ix + is + 2, iy + is + 2, argb(alpha, 0x090E26));
                g.renderOutline(ix - 2, iy - 2, is + 4, is + 4, argb(alpha, 0xFFD86B));
                if (!ci.icon.isEmpty() && alpha > 0.15F) {
                    drawIconSafe(g, ci.icon, ix, iy, is);
                } else {
                    g.drawString(font, "★", ix + 4, iy + 4, argb(alpha, 0xFFD86B), false);
                }
                int tx = ix + is + 8;
                int ty = y + (ci.chapterTitle.getString().isEmpty() ? (h - ci.lines.size() * font.lineHeight) / 2 : 5);
                if (!ci.chapterTitle.getString().isEmpty()) {
                    g.drawString(font, "▶ " + ci.chapterTitle.getString(), tx, ty, argb(alpha, 0xFFD86B), true);
                    ty += 10;
                }
                for (FormattedCharSequence line : ci.lines) {
                    g.drawString(font, line, tx, ty, argb(alpha, 0xFFFFFF), true);
                    ty += font.lineHeight;
                }
            }
            default -> {
            }
        }
        if (ci.pts != null && alpha > 0.05F) {
            FormattedCharSequence pSeq = style(ci.pts).getVisualOrderText();
            int pw = font.width(pSeq);
            int px = x + w - pw - 8;
            int py = y + (theme == Theme.TELEMETRY ? 12 + (h - 12 - font.lineHeight) / 2 : (h - font.lineHeight) / 2);
            g.drawString(font, pSeq, px, py, argb(alpha, ci.score >= 0 ? 0x7CFC7C : 0xFF6B6B), theme != Theme.TELEMETRY);
        }
    }

    private static void drawIconSafe(GuiGraphics g, Icon icon, int x, int y, int size) {
        icon.draw(g, x, y, size, size);
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
    }

    private static float ease(float f) {
        return 1F - (1F - f) * (1F - f) * (1F - f);
    }

    private static float easeExpo(float f) {
        return f >= 1F ? 1F : 1F - (float) Math.pow(2D, -8D * f);
    }

    private static float easeBack(float f) {
        float c1 = 1.70158F, c3 = c1 + 1F, u = f - 1F;
        return 1F + c3 * u * u * u + c1 * u * u;
    }

    private static float easeBounce(float x) {
        float n1 = 7.5625F, d1 = 2.75F;
        if (x < 1F / d1) return n1 * x * x;
        if (x < 2F / d1) {
            x -= 1.5F / d1;
            return n1 * x * x + 0.75F;
        }
        if (x < 2.5F / d1) {
            x -= 2.25F / d1;
            return n1 * x * x + 0.9375F;
        }
        x -= 2.625F / d1;
        return n1 * x * x + 0.984375F;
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
            case ARCADE -> 0x00F0FF;
            case GRIMOIRE -> 0xE6C16A;
            case TELEMETRY -> 0x38E8FF;
            case RETRO -> 0xFFD86B;
            default -> 0xE0E0E0;
        };
    }

    private void bar(GuiGraphics g, Bar bar, int x, float y, int w, float since, float t, float alpha) {
        float filled = ease(Mth.clamp(since / 30F, 0F, 1F)) * bar.part;
        text(g, bar.name.getVisualOrderText(), x, y, 1F, false, t, alpha);
        FormattedCharSequence score = style(bar.score).getVisualOrderText();
        text(g, score, x + w - font.width(score), y, 1F, false, t, alpha);
        int by = (int) y + font.lineHeight + 2;
        int bh = 5;
        int fillW = Math.round(w * filled);

        if (theme == Theme.TELEMETRY) {
            // Segmented reactor cells
            int cells = 18;
            float step = w / (float) cells;
            int lit = Math.round(cells * filled);
            for (int i = 0; i < cells; i++) {
                int cx0 = x + Math.round(i * step), cx1 = x + Math.round((i + 1) * step) - 2;
                if (cx1 <= cx0) cx1 = cx0 + 1;
                boolean on = i < lit;
                int col = on ? (bar.part >= 1F ? 0xFFB84D : 0x38E8FF) : 0x1A3D4D;
                g.fill(cx0, by, cx1, by + bh, argb(on ? alpha : alpha * 0.45F, col));
            }
        } else {
            g.fill(x, by, x + w, by + bh, argb(alpha * 0.25F, theme == Theme.REPORT ? 0x503820 : 0xFFFFFF));
            g.fill(x, by, x + fillW, by + bh, argb(alpha, bar.part >= 1F && since >= 30F ? 0xFFD86B : accent()));
            if (theme == Theme.RETRO) {
                g.renderOutline(x - 1, by - 1, w + 2, bh + 2, argb(alpha * 0.8F, 0xFFFFFF));
            } else if (theme == Theme.GRIMOIRE) {
                diamond(g, x, by + bh / 2, 2, argb(alpha, 0xFFE08A));
                diamond(g, x + w, by + bh / 2, 2, argb(alpha, 0xFFE08A));
            } else if (theme == Theme.ARCADE && fillW > 2) {
                g.fill(x + fillW - 2, by - 1, x + fillW + 1, by + bh + 1, argb(alpha, 0xFFFFFF));
            }
        }
        // Smooth travelling sheen sweep + golden rim when a chapter reaches 100%
        if (bar.part >= 1F && since > 28F && since < 48F) {
            float sp = (since - 28F) / 20F;
            int sx0 = Math.max(x, Math.round(x + (w + 24) * sp - 24));
            int sx1 = Math.min(x + w, sx0 + 20);
            if (sx1 > sx0) {
                g.fill(sx0, by - 1, sx1, by + bh + 1, argb(Mth.sin(sp * Mth.PI) * 0.85F, 0xFFFFFF));
            }
            g.renderOutline(x - 1, by - 1, w + 2, bh + 2, argb((1F - sp) * 0.8F, 0xFFE082));
        }
    }

    /** Ornate closing certificate card: team, date, rank badge, score bar, milestone showcase & interactive buttons. */
    private void summary(GuiGraphics g, int mouseX, int mouseY, float t, boolean cleanFrame) {
        float in = easeBack(Mth.clamp((t - card) / 14F, 0F, 1F));
        float alpha = Mth.clamp((t - card) / 10F, 0F, 1F);
        int badge = reached == null || reached.image().isEmpty() ? 0 : Math.min(52, reached.size());
        List<Component> facts = new ArrayList<>();
        if (settings.showMax() && !result.perChapter().isEmpty()) {
            long full = result.perChapter().values().stream().filter(v -> v[1] > 0 && v[0] >= v[1]).count();
            facts.add(Component.translatable("quest_clusters.settlement.summary_chapters", full, result.perChapter().size()));
        }
        facts.add(Component.translatable("quest_clusters.settlement.summary_nodes", result.nodes().size()));

        int w = Math.min(width - 24, 320);
        List<FormattedCharSequence> title = font.split(style(ClusterText.text(settings.title())), w - 32);
        boolean hasTrophies = !trophies.isEmpty();
        int trophyBlock = hasTrophies ? 36 : 0;
        int h = 24 + title.size() * 14 + 14 + 30 + (reached == null ? 0 : badge + 38) + 18 + trophyBlock;

        float fitScale = Math.min(1F, (height - (cleanFrame ? 20F : 46F)) / h);
        float drawScale = fitScale * (0.88F + 0.12F * in);
        float cx = width / 2F, cy = height / 2F - (cleanFrame ? 0F : 8F);

        g.pose().pushPose();
        g.pose().translate(cx, cy, 200F);
        g.fill((int) -cx - 2, (int) -cy - 2, (int) (width - cx) + 2, (int) (height - cy) + 2, argb(alpha * 0.76F, 0));
        g.pose().scale(drawScale, drawScale, 1F);

        int x = -w / 2, y = -h / 2;
        int paper = switch (theme) {
            case REPORT -> 0xF3E9D2;
            case NEON -> 0x100A26;
            case TERMINAL -> 0x050C07;
            case PODIUM -> 0x1A0E22;
            case JOURNEY -> 0x1F2C1C;
            case ARCADE -> 0x120A2A;
            case GRIMOIRE -> 0x170E24;
            case TELEMETRY -> 0x06151E;
            case RETRO -> 0x101A42;
            default -> 0x141418;
        };
        SettlementFx.drawCertificateFrame(g, x, y, w, h, argb(alpha, paper), argb(alpha, accent()), argb(alpha * 0.35F, accent()));

        int at = y + 11;
        for (FormattedCharSequence line : title) {
            centred(g, line, at, 1.4F, true, t, alpha);
            at += 14;
        }
        String subMeta = (teamName != null ? teamName.getString() + "  ·  " : "") + dateStamp;
        int subCol = theme == Theme.REPORT ? 0x6E563A : 0x9AA4B2;
        g.drawCenteredString(font, style(Component.literal(subMeta)), 0, at + 1, argb(alpha * 0.9F, subCol));
        at += 15;

        // Divider line with centre diamond
        g.fill(x + 20, at, -6, at + 1, argb(alpha * 0.35F, accent()));
        diamond(g, 0, at, 2, argb(alpha * 0.85F, accent()));
        g.fill(7, at, x + w - 20, at + 1, argb(alpha * 0.35F, accent()));
        at += 7;

        if (reached != null) {
            if (badge > 0) {
                var rl = com.questclusters.client.Textures.file(reached.image());
                int[] size = rl == null ? null : com.questclusters.client.Textures.size(rl);
                int bw = size == null ? badge : Math.max(1, badge * frameWidth(rl, size) / Math.max(1, size[2]));
                ClusterRender.textureFill(g, reached.image(), ClusterStyle.MODE_STRETCH, 0, -bw / 2, at, bw, badge, 1F, alpha);
                at += badge + 4;
            }
            centred(g, style(ClusterText.text(reached.name())).getVisualOrderText(), at + 2, 3F, false, t, alpha);
            at += 32;
        }

        Component total = settings.showMax()
                ? Component.translatable("quest_clusters.settlement.total", result.total(), result.max(), String.format("%.1f", result.percent()))
                : Component.translatable("quest_clusters.settlement.total_nomax", result.total());
        centred(g, style(total).getVisualOrderText(), at, 1.25F, false, t, alpha);
        at += 15;

        if (settings.showMax() && result.max() > 0) {
            int bw = w - 64;
            int fill = Math.round(bw * Mth.clamp((float) (result.percent() / 100D), 0F, 1F));
            g.fill(-bw / 2, at, bw / 2, at + 4, argb(alpha * 0.22F, theme == Theme.REPORT ? 0x503820 : 0xFFFFFF));
            g.fill(-bw / 2, at, -bw / 2 + fill, at + 4, argb(alpha, accent()));
            at += 9;
        } else {
            at += 6;
        }

        // Compact side-by-side stat pills
        String joinedFacts = String.join("   ·   ", facts.stream().map(Component::getString).toList());
        centred(g, style(Component.literal(joinedFacts)).getVisualOrderText(), at, 0.95F, false, t, alpha * 0.9F);
        at += 14;

        // Milestone trophy showcase row
        trophyBoxes.clear();
        Trophy hoveredTrophy = null;
        if (hasTrophies) {
            int n = trophies.size();
            int slot = 20, gap = 4;
            int rowW = n * slot + (n - 1) * gap;
            int sx = -rowW / 2;
            int sy = at + 4;
            for (int i = 0; i < n; i++) {
                Trophy tr = trophies.get(i);
                int ix = sx + i * (slot + gap);
                // Convert local card coords to screen coords for hover detection
                int scrX0 = Math.round(cx + ix * drawScale), scrY0 = Math.round(cy + sy * drawScale);
                int scrS = Math.max(8, Math.round(slot * drawScale));
                trophyBoxes.add(new int[]{scrX0, scrY0, scrS, i});
                boolean hover = !cleanFrame && mouseX >= scrX0 && mouseX < scrX0 + scrS && mouseY >= scrY0 && mouseY < scrY0 + scrS;
                if (hover) hoveredTrophy = tr;
                g.fill(ix, sy, ix + slot, sy + slot, argb(alpha * (hover ? 0.65F : 0.35F), theme == Theme.REPORT ? 0x8B6F47 : 0x000000));
                g.renderOutline(ix, sy, slot, slot, argb(alpha * (hover ? 1F : 0.45F), accent()));
                if (alpha > 0.2F) {
                    drawIconSafe(g, tr.icon(), ix + 2, sy + 2, 16);
                }
            }
        }
        g.pose().popPose();

        // Action buttons below the certificate + hover tooltip for showcase trophies
        encoreBtn[2] = shotBtn[2] = 0;
        if (!cleanFrame && alpha > 0.75F) {
            g.pose().pushPose();
            g.pose().translate(0F, 0F, 260F);
            int btnY = Math.min(height - 20, Math.round(cy + (h / 2F) * drawScale) + 6);
            Component cLabel = Component.translatable("quest_clusters.settlement.btn_encore");
            Component pLabel = Component.translatable("quest_clusters.settlement.btn_screenshot");
            int cw1 = font.width(cLabel) + 14, cw2 = font.width(pLabel) + 14;
            int totalBtnW = cw1 + 8 + cw2;
            int bx1 = (width - totalBtnW) / 2, bx2 = bx1 + cw1 + 8;
            drawPillButton(g, bx1, btnY, cw1, 15, cLabel, mouseX, mouseY, encoreBtn);
            drawPillButton(g, bx2, btnY, cw2, 15, pLabel, mouseX, mouseY, shotBtn);

            if (hoveredTrophy != null) {
                String ptsText = hoveredTrophy.score() != 0 ? " (" + (hoveredTrophy.score() > 0 ? "+" : "") + hoveredTrophy.score() + ")" : "";
                Component tip = hoveredTrophy.title().copy().append(Component.literal(ptsText).withStyle(ChatFormatting.GOLD));
                g.renderTooltip(font, tip, mouseX, mouseY);
            }
            g.pose().popPose();
        }
    }

    private void drawPillButton(GuiGraphics g, int x, int y, int w, int h, Component label, int mx, int my, int[] box) {
        box[0] = x;
        box[1] = y;
        box[2] = w;
        box[3] = h;
        boolean hover = mx >= x && mx < x + w && my >= y && my < y + h;
        g.fill(x, y, x + w, y + h, hover ? 0xE0222A38 : 0xB812161E);
        g.renderOutline(x, y, w, h, hover ? (0xFF000000 | accent()) : (0x88000000 | accent()));
        g.drawCenteredString(font, label, x + w / 2, y + 4, hover ? 0xFFFFFFFF : 0xFFD0D8E2);
    }

    private void centred(GuiGraphics g, FormattedCharSequence seq, float y, float scale, boolean title, float t, float alpha) {
        text(g, seq, -font.width(seq) * scale / 2F, y, scale, title, t, alpha);
    }

    /** One line of text in the theme's colour and effect. */
    private void text(GuiGraphics g, FormattedCharSequence seq, float x, float y, float scale, boolean title, float t, float alpha) {
        if (alpha < 0.05F) return;
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1F);
        switch (theme) {
            case REPORT -> g.drawString(font, seq, 0, 0, argb(alpha, title ? 0x5A2E0C : 0x3B2A1A), false);
            case TERMINAL -> g.drawString(font, seq, 0, 0, argb(alpha, 0x33FF66), false);
            case NEON, ARCADE -> {
                int glow = title ? Mth.hsvToRgb((t / 100F) % 1F, 0.72F, 1F)
                        : (theme == Theme.ARCADE ? 0xFF2E93 : 0x40E0FF);
                FormattedCharSequence flat = uncoloured(seq);
                for (int[] d : new int[][]{{-1, 0}, {1, 0}, {0, -1}, {0, 1}}) {
                    g.drawString(font, flat, d[0], d[1], argb(alpha * 0.32F, glow), false);
                }
                g.drawString(font, seq, 0, 0, argb(alpha, title ? glow : 0xFFFFFF), false);
            }
            case GRIMOIRE -> g.drawString(font, seq, 0, 0, argb(alpha, title ? 0xFFE08A : 0xF5EAD4), true);
            case TELEMETRY -> g.drawString(font, seq, 0, 0, argb(alpha, title ? 0x48F0FF : 0xD8F6FF), false);
            case RETRO -> {
                if (title) {
                    g.drawString(font, uncoloured(seq), 1, 1, argb(alpha * 0.85F, 0x7A2E00), false);
                }
                g.drawString(font, seq, 0, 0, argb(alpha, title ? 0xFFE066 : 0xFFFFFF), true);
            }
            case PODIUM -> g.drawString(font, seq, 0, 0, argb(alpha, title ? 0xFFD86B : 0xFFFFFF), true);
            default -> g.drawString(font, seq, 0, 0, argb(alpha, 0xFFFFFF), true);
        }
        g.pose().popPose();
    }

    private void rank(GuiGraphics g, RankItem r, float y, float since, float t) {
        float s = 1F, rot = 0F, alpha = 1F, dropY = 0F;
        switch (theme) {
            case REPORT -> {
                float f = Mth.clamp(since / 6F, 0F, 1F);
                s = 1F + (1F - f) * 2F;
                alpha = f;
                rot = -0.24F;
            }
            case PODIUM -> {
                float f = Mth.clamp(since / 14F, 0F, 1F);
                s = easeBack(f);
                alpha = Mth.clamp(since / 4F, 0F, 1F);
            }
            case NEON -> {
                float f = ease(Mth.clamp(since / 10F, 0F, 1F));
                s = (0.6F + 0.4F * f) * (1F + 0.05F * Mth.sin(t / 6F));
                alpha = f;
            }
            case CREDITS -> {
                float f = ease(Mth.clamp(since / 16F, 0F, 1F));
                s = 1.35F - 0.35F * f;
                alpha = f;
            }
            case JOURNEY -> {
                float f = Mth.clamp(since / 12F, 0F, 1F);
                s = easeBack(f);
                alpha = Mth.clamp(since / 5F, 0F, 1F);
            }
            case ARCADE -> {
                float f = Mth.clamp(since / 10F, 0F, 1F);
                s = f < 1F ? 1.8F - 0.8F * ease(f) : 1F + 0.03F * Mth.sin(t / 4F);
                alpha = Mth.clamp(since / 3F, 0F, 1F);
            }
            case GRIMOIRE -> {
                float f = ease(Mth.clamp(since / 18F, 0F, 1F));
                s = 0.75F + 0.25F * f;
                alpha = f;
            }
            case TELEMETRY -> {
                alpha = Mth.clamp(since / 4F, 0F, 1F);
                s = 1F;
            }
            case RETRO -> {
                float f = Mth.clamp(since / 18F, 0F, 1F);
                dropY = -(1F - easeBounce(f)) * 28F;
                alpha = Mth.clamp(since / 3F, 0F, 1F);
            }
            default -> {
            }
        }
        if (s <= 0.01F) return;
        float cx = width / 2F, cy = y + r.height / 2F + dropY;
        g.pose().pushPose();
        g.pose().translate(cx, cy, 0);
        g.pose().mulPose(com.mojang.math.Axis.ZP.rotation(rot));
        g.pose().scale(s, s, 1F);
        float top = -r.height / 2F;

        // Theme-specific rank stage props behind badge/text
        if (theme == Theme.PODIUM) {
            for (int i = 0; i < 8; i++) {
                g.pose().pushPose();
                g.pose().mulPose(com.mojang.math.Axis.ZP.rotation(t / 40F + i * Mth.PI / 4F));
                g.fillGradient(-3, 0, 3, (int) (r.height * 0.9F + 20), ((int) (alpha * 0x50) << 24) | 0xFFD86B, 0x00FFD86B);
                g.pose().popPose();
            }
        } else if (theme == Theme.GRIMOIRE) {
            float sealR = Math.max(28F, r.height * 0.72F);
            SettlementFx.circle(g, 0, 0, sealR, 24, 1.1F, argb(alpha * 0.65F, 0xFFE08A));
            SettlementFx.polygon(g, 0, 0, sealR * 0.96F, 4, t * 0.03F, 1F, argb(alpha * 0.55F, 0xE6C16A));
            SettlementFx.polygon(g, 0, 0, sealR * 0.96F, 4, t * 0.03F + Mth.PI / 4F, 1F, argb(alpha * 0.55F, 0xB87CFF));
        } else if (theme == Theme.CREDITS) {
            int barW = Math.round(ease(Mth.clamp(since / 18F, 0F, 1F)) * 90F);
            g.fill(-barW, (int) top - 4, barW, (int) top - 3, argb(alpha * 0.65F, 0xFFD86B));
            g.fill(-barW, (int) (r.height / 2F) + 4, barW, (int) (r.height / 2F) + 5, argb(alpha * 0.65F, 0xFFD86B));
        } else if (theme == Theme.JOURNEY) {
            // Finisher flag post beside the rank
            int fx = 42, fy = (int) (r.height / 2F) - 2;
            g.fill(fx, fy - 26, fx + 2, fy + 2, argb(alpha, 0xE8D9A8));
            int wave = Math.round(Mth.sin(t * 0.25F) * 2F);
            g.fill(fx + 2, fy - 25, fx + 16, fy - 17 + wave, argb(alpha, 0xE05A47));
        } else if (theme == Theme.TELEMETRY) {
            int lock = Math.round((1F - ease(Mth.clamp(since / 10F, 0F, 1F))) * 22F);
            int bw = Math.max(84, r.badgeSize + 44), bh = r.height + 12;
            SettlementFx.hudCorners(g, -bw / 2 - lock, (int) top - 6 - lock, bw + lock * 2, bh + lock * 2, 8,
                    argb(alpha, since < 10F ? 0xFFB03A : 0x38E8FF));
        } else if (theme == Theme.RETRO) {
            // 16-bit golden pixel crown above the rank
            int cy0 = (int) top;
            g.fill(-9, cy0 + 4, 10, cy0 + 7, argb(alpha, 0xFFD86B));
            g.fill(-9, cy0, -6, cy0 + 4, argb(alpha, 0xFFE88A));
            g.fill(-1, cy0 - 2, 2, cy0 + 4, argb(alpha, 0xFFF2A6));
            g.fill(7, cy0, 10, cy0 + 4, argb(alpha, 0xFFE88A));
            g.fill(0, cy0 + 2, 1, cy0 + 4, argb(alpha, 0xFF3B5C));
            top += 10;
        }

        if (r.badgeSize > 0) {
            var rl = com.questclusters.client.Textures.file(r.badge);
            int[] size = rl == null ? null : com.questclusters.client.Textures.size(rl);
            int bh = r.badgeSize, bw = size == null ? bh : Math.max(1, bh * frameWidth(rl, size) / Math.max(1, size[2]));
            ClusterRender.textureFill(g, r.badge, ClusterStyle.MODE_STRETCH, 0, -bw / 2, (int) top, bw, bh, 1F, alpha);
            top += bh + 6;
        }

        FormattedCharSequence rawSeq = r.name.getVisualOrderText();
        if (length(rawSeq) > 0) {
            FormattedCharSequence seq = theme == Theme.TERMINAL && since < 14F
                    ? scrambleSeq(r.name.getString(), since / 14F) : rawSeq;
            int w = font.width(seq);
            g.pose().translate(0, top, 0);
            g.pose().scale(3F, 3F, 1F);
            int a = Math.max(4, (int) (alpha * 255)) << 24;
            if (theme == Theme.REPORT) {
                int c = a | 0xC0392B;
                g.renderOutline(-w / 2 - 3, -2, w + 6, font.lineHeight + 3, c);
                g.drawString(font, uncoloured(seq), -w / 2, 0, c, false);
            } else if (theme == Theme.ARCADE) {
                // Chromatic RGB split converging onto the centre
                int split = Math.round((1F - ease(Mth.clamp(since / 11F, 0F, 1F))) * 14F);
                if (split > 0 || stage.isGlitching()) {
                    int off = Math.max(1, split);
                    g.drawString(font, uncoloured(seq), -w / 2 - off, 0, argb(alpha * 0.65F, 0x00F0FF), false);
                    g.drawString(font, uncoloured(seq), -w / 2 + off, 0, argb(alpha * 0.65F, 0xFF2E93), false);
                }
                g.drawString(font, seq, -w / 2, 0, a | 0xFFFFFF, true);
            } else if (theme == Theme.TELEMETRY && (since < 10F || stage.isGlitching())) {
                int jitter = ((int) (t * 3) % 3) - 1;
                g.drawString(font, uncoloured(seq), -w / 2 + jitter * 2, 0, argb(alpha * 0.6F, 0x00F0FF), false);
                g.drawString(font, seq, -w / 2, 0, a | 0xFFE082, false);
            } else if (theme == Theme.RETRO) {
                g.drawString(font, uncoloured(seq), -w / 2 + 1, 1, argb(alpha, 0x5E2400), false);
                g.drawString(font, seq, -w / 2, 0, a | 0xFFFFFF, false);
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

    private FormattedCharSequence scrambleSeq(String target, float progress) {
        int locked = Math.round(target.length() * Mth.clamp(progress, 0F, 1F));
        StringBuilder sb = new StringBuilder(target.length());
        for (int i = 0; i < target.length(); i++) {
            if (i < locked) sb.append(target.charAt(i));
            else sb.append(SCRAMBLE.charAt((age * 3 + i * 7) % SCRAMBLE.length()));
        }
        return style(Component.literal(sb.toString())).getVisualOrderText();
    }

    private static int frameWidth(net.minecraft.resources.ResourceLocation rl, int[] size) {
        var f = com.questclusters.client.Textures.frame(rl, 0L);
        return f == null ? size[0] : Math.max(1, Math.round((f.u1() - f.u0()) * size[0]));
    }

    /** Triggers the rank-reveal climax: custom or theme-matched finale visuals + sound. */
    private void reveal(RankItem r, float x, float y) {
        var sounds = minecraft == null ? null : minecraft.getSoundManager();
        var own = sound(settings.staging().rankSound());
        if (own != null && sounds != null) {
            sounds.play(new SimpleSoundInstance(own, SoundSource.MASTER, 1F, 1F, RandomSource.create(), false, 0,
                    SoundInstance.Attenuation.NONE, 0D, 0D, 0D, true));
            sounds = null;
        }

        String finale = settings.staging().finale();
        boolean particlesOff = settings.staging().particles().equals("none") || finale.equals("none");
        if (!particlesOff) {
            String kind = finale.equals("theme") ? defaultFinaleForTheme() : finale;
            switch (kind) {
                case "shockwave" -> {
                    stage.addShockwave(x, y, 130F, 22, accent());
                    stage.addShockwave(x, y, 88F, 16, 0xFFFFFF);
                    stage.shake(theme == Theme.REPORT ? 2.6F : 2.0F, 7);
                    if (theme == Theme.ARCADE) stage.burstConfetti(x, y, 75);
                }
                case "fireworks" -> {
                    stage.explode(x, y, accent(), 28);
                    stage.explode(x - 65F, y - 24F, 0xFF6B9A, 22);
                    stage.explode(x + 65F, y - 24F, 0x40E0FF, 22);
                    stage.launchRocket(width * 0.25F, height, height * 0.28F);
                    stage.launchRocket(width * 0.75F, height, height * 0.28F);
                    stage.shake(1.8F, 6);
                }
                case "spotlight" -> {
                    stage.startSpotlight(90);
                    stage.addShockwave(x, y, 110F, 24, 0xFFE082);
                    if (theme == Theme.PODIUM || !finale.equals("theme")) {
                        stage.burstConfetti(x, y, 90);
                    }
                }
                case "glitch" -> {
                    stage.startGlitch(14);
                    stage.addShockwave(x, y, 105F, 16, 0x00F0FF);
                    stage.shake(1.5F, 5);
                }
                default -> {
                }
            }
        }

        if (sounds != null) {
            switch (theme) {
                case PODIUM, ARCADE, RETRO -> sounds.play(SimpleSoundInstance.forUI(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1F, 0.6F));
                case REPORT -> sounds.play(SimpleSoundInstance.forUI(SoundEvents.ANVIL_LAND, 1.6F, 0.25F));
                case GRIMOIRE -> {
                    sounds.play(SimpleSoundInstance.forUI(SoundEvents.ENCHANTMENT_TABLE_USE, 1.05F, 0.65F));
                    sounds.play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 1.2F, 0.8F));
                }
                case TELEMETRY -> sounds.play(SimpleSoundInstance.forUI(SoundEvents.BEACON_ACTIVATE, 1.35F, 0.55F));
                case TERMINAL -> sounds.play(SimpleSoundInstance.forUI(SoundEvents.PLAYER_LEVELUP, 1.5F, 0.45F));
                case JOURNEY, NEON -> sounds.play(SimpleSoundInstance.forUI(SoundEvents.PLAYER_LEVELUP, 1.0F, 0.55F));
                default -> {
                }
            }
        }
    }

    private String defaultFinaleForTheme() {
        return switch (theme) {
            case REPORT, NEON, ARCADE -> "shockwave";
            case PODIUM, GRIMOIRE, CREDITS -> "spotlight";
            case TELEMETRY, TERMINAL -> "glitch";
            case RETRO, JOURNEY -> "fireworks";
        };
    }

    private void backdrop(GuiGraphics g, float t, float charge) {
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
            case ARCADE -> SettlementFx.arcadeBackdrop(g, width, height, t, scroll);
            case GRIMOIRE -> SettlementFx.grimoireBackdrop(g, width, height, t, scroll, charge);
            case TELEMETRY -> SettlementFx.telemetryBackdrop(g, width, height, t, scroll, charge);
            case RETRO -> SettlementFx.retroBackdrop(g, width, height, t, scroll);
            default -> g.fill(0, 0, width, height, 0xF0000000);
        }
        if (!settings.background().isEmpty()) {
            ClusterRender.textureFill(g, settings.background(), settings.backgroundMode(), 8, 0, 0, width, height, 1F, 1F);
        }
    }

    /** Ambient particle layer between backdrop and scrolling content. */
    private void drift(GuiGraphics g, float t) {
        String kind = settings.staging().particles();
        if (kind.equals("none") || kind.equals("fireworks")) return;
        if (kind.equals("theme")) {
            kind = switch (theme) {
                case GRIMOIRE -> "runes";
                case ARCADE -> "starlight";
                default -> "";
            };
            if (kind.isEmpty()) return;
        }
        SettlementFx.driftLayer(g, font, kind, width, height, t);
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

    /** Edge fades, terminal scanlines, and suspense vignette focus. */
    private void overlay(GuiGraphics g, float t, float charge) {
        if (theme == Theme.TERMINAL) {
            for (int y = 0; y < height; y += 3) g.fill(0, y, width, y + 1, 0x40000000);
            int band = (int) ((t * 2) % (height + 60)) - 30;
            g.fillGradient(0, band, width, band + 30, 0x0000FF66, 0x1000FF66);
        }
        int edge = switch (theme) {
            case REPORT -> 0xFF1A110B;
            case NEON -> 0xFF070818;
            case JOURNEY -> 0xFF1B281C;
            case ARCADE -> 0xFF0B0720;
            case GRIMOIRE -> 0xFF10081A;
            case TELEMETRY -> 0xFF040C12;
            case RETRO -> 0x00000000;
            default -> 0xFF000000;
        };
        if (edge != 0) {
            g.fillGradient(0, 0, width, 36, edge, edge & 0x00FFFFFF);
            int bottomEdge = theme == Theme.NEON ? 0xFF1A0B2E : theme == Theme.ARCADE ? 0x901F092B : edge;
            g.fillGradient(0, height - 36, width, height, bottomEdge & 0x00FFFFFF, bottomEdge);
        }
        SettlementFx.suspenseVignette(g, width, height, charge);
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
        if (card >= 0 && key == GLFW.GLFW_KEY_C) {
            float rx = width * (0.22F + (age * 37 % 56) / 100F);
            float ry = height * (0.24F + (age * 19 % 34) / 100F);
            stage.celebrateAt(rx, ry, true);
            return true;
        }
        if (card >= 0 && key == GLFW.GLFW_KEY_P && cleanShotCountdown == 0) {
            cleanShotCountdown = 2;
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
        if (card >= 0 && b == 0) {
            if (inside(x, y, encoreBtn)) {
                stage.celebrateAt(width * 0.35F, height * 0.32F, true);
                stage.celebrateAt(width * 0.65F, height * 0.32F, false);
                return true;
            }
            if (inside(x, y, shotBtn) && cleanShotCountdown == 0) {
                cleanShotCountdown = 2;
                return true;
            }
            // Clicking anywhere on the celebration stage launches a firework burst right at the cursor!
            stage.celebrateAt((float) x, (float) y, true);
            return true;
        }
        fast = true;
        return true;
    }

    private static boolean inside(double mx, double my, int[] box) {
        return box[2] > 0 && mx >= box[0] && mx < box[0] + box[2] && my >= box[1] && my < box[1] + box[3];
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
        if (card >= 0) {
            card = -1;
            cardDismissed = true;
        }
        age = Math.max(age, OPENING);
        scroll = Math.max(-height * 0.6F, Math.min(contentHeight, scroll - (float) dy * 20F));
        RankItem rank = rankItem();
        if (rank != null && scroll > top(rank) + rank.height / 2F - height * 0.55F) {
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
