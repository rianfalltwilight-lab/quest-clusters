package com.questclusters.data;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ScoringTest {
    static ScoreCalc.Progress progress(Set<Long> done, Map<Long, Long> times) {
        return new ScoreCalc.Progress() {
            public boolean questExists(long id) { return id != 99; }
            public boolean isCompleted(long id) { return done.contains(id); }
            public OptionalLong completedAt(long id) { return times.containsKey(id) ? OptionalLong.of(times.get(id)) : OptionalLong.empty(); }
            public long chapterOf(long id) { return id < 10 ? 1 : 2; }
        };
    }

    @Test
    void stagingIsStoredAndKeptInRange() {
        var d = SettlementSettings.DEFAULT;
        var custom = new SettlementSettings(d.title(), d.intro(), d.outro(), d.ranks(), true, true, "journey", "", 0,
                new SettlementSettings.Staging(2F, 0F, "sakura", "minecraft:music.menu", "minecraft:block.bell.use"));
        var read = ScoringNbt.readSettings(ScoringNbt.write(java.util.Map.of(), custom, net.minecraft.nbt.CompoundTag::new));
        assertEquals(custom, read);
        assertEquals(custom.staging(), custom.withLook("neon", "", 0).staging());
        var old = ScoringNbt.readSettings(ScoringNbt.write(java.util.Map.of(), d, net.minecraft.nbt.CompoundTag::new));
        assertEquals(SettlementSettings.Staging.DEFAULT, old.staging(), "files without these keys play as before");
        var wild = new SettlementSettings.Staging(99F, -3F, "bogus", null, "x".repeat(300));
        assertEquals(new SettlementSettings.Staging(4F, 1F, "theme", "", ""), wild);

        var wild7 = new SettlementSettings.Staging(1.5F, 2F, "matrix", "", "", "bogus_finale", false);
        assertEquals("theme", wild7.finale(), "unknown finale falls back to theme");
        assertFalse(wild7.showIcons());
    }

    @Test
    void allThemesParticlesAndFinalesRoundTrip() {
        var d = SettlementSettings.DEFAULT;
        assertEquals(10, SettlementSettings.THEMES.size());
        assertEquals(10, SettlementSettings.PARTICLES.size());
        assertEquals(6, SettlementSettings.FINALES.size());
        for (int i = 0; i < SettlementSettings.THEMES.size(); i++) {
            String theme = SettlementSettings.THEMES.get(i);
            String particle = SettlementSettings.PARTICLES.get(i % SettlementSettings.PARTICLES.size());
            String finale = SettlementSettings.FINALES.get(i % SettlementSettings.FINALES.size());
            boolean showIcons = (i % 2) == 0;
            var s = new SettlementSettings(d.title(), d.intro(), d.outro(), d.ranks(), true, true, theme, "", 0,
                    new SettlementSettings.Staging(1.25F, 1.5F, particle, "", "", finale, showIcons));
            var fromNbt = ScoringNbt.readSettings(ScoringNbt.write(Map.of(), s, net.minecraft.nbt.CompoundTag::new));
            assertEquals(s, fromNbt, "NBT round-trip for theme=" + theme + ", particle=" + particle + ", finale=" + finale);

            var buf = io.netty.buffer.Unpooled.buffer();
            ScoringCodecs.SETTINGS.encode(buf, s);
            var fromNet = ScoringCodecs.SETTINGS.decode(buf);
            assertEquals(s, fromNet, "network codec round-trip for theme=" + theme);
            assertEquals(0, buf.readableBytes());
        }
    }

    @Test
    void totalsChaptersAndNodeOrder() {
        Map<Long, ScoreEntry> e = new LinkedHashMap<>();
        e.put(1L, new ScoreEntry(10, "First", false));
        e.put(2L, new ScoreEntry(20, "", false));
        e.put(11L, new ScoreEntry(30, "Second", false));
        e.put(12L, new ScoreEntry(0, "Story only", false));
        e.put(99L, new ScoreEntry(1000, "deleted quest", false)); // no longer exists: ignored
        var r = ScoreCalc.compute(e, progress(Set.of(1L, 11L, 12L), Map.of(1L, 500L, 11L, 100L, 12L, 300L)));
        assertEquals(40, r.total());
        assertEquals(60, r.max());
        assertEquals(List.of("Second", "Story only", "First"), r.nodes().stream().map(ScoreCalc.Node::text).toList(), "by completion time");
        assertArrayEquals(new int[]{10, 30}, r.perChapter().get(1L));
        assertArrayEquals(new int[]{30, 30}, r.perChapter().get(2L));
        assertEquals(66.666, r.percent(), 0.01);
    }

    @Test
    void penaltiesAndEmpty() {
        Map<Long, ScoreEntry> e = Map.of(1L, new ScoreEntry(-5, "", false));
        var r = ScoreCalc.compute(e, progress(Set.of(1L), Map.of()));
        assertEquals(-5, r.total());
        assertEquals(0, r.max());
        assertEquals(0D, r.percent());
        assertTrue(new ScoreEntry(0, "", false).isEmpty());
    }

    @Test
    void ranks() {
        var s = SettlementSettings.DEFAULT;
        assertEquals("&6S", s.rankFor(95));
        assertEquals("&eA", s.rankFor(75));
        assertEquals("&7C", s.rankFor(0));
        var parsed = SettlementSettings.parseRanks(List.of("50=B", "bad", "100=SS", "x=1"));
        var custom = new SettlementSettings("t", List.of(), List.of(), parsed, true, true);
        assertEquals("SS", custom.rankFor(100));
        assertEquals("", custom.rankFor(10), "below every threshold");
        assertEquals(List.of("100=SS", "50=B"), custom.rankLines());
    }

    @Test
    void leaderboardOrder() {
        var rows = ScoreCalc.sort(List.of(new ScoreCalc.Row("b", 5, 10, false), new ScoreCalc.Row("a", 5, 10, true),
                new ScoreCalc.Row("c", 7, 0, false), new ScoreCalc.Row("d", 5, 50, false)));
        assertEquals(List.of("c", "d", "a", "b"), rows.stream().map(ScoreCalc.Row::team).toList());
    }

    @Test
    void scoringFileRoundTrip() {
        Map<Long, ScoreEntry> e = new LinkedHashMap<>();
        e.put(0xD0L, new ScoreEntry(10, "&6第一步", false));
        e.put(0xD9L, new ScoreEntry(0, "", true));
        var settings = new SettlementSettings("&lT", List.of("a", "b"), List.of("end"),
                List.of(new SettlementSettings.Rank(80, "A"), new SettlementSettings.Rank(0, "C")), false, false);
        var tag = ScoringNbt.write(e, settings, net.minecraft.nbt.CompoundTag::new);
        assertEquals(e, ScoringNbt.readEntries(tag));
        assertEquals(settings, ScoringNbt.readSettings(tag));
        assertEquals(SettlementSettings.DEFAULT, ScoringNbt.readSettings(new net.minecraft.nbt.CompoundTag()), "missing section = defaults");
    }

    @Test
    void rankBadgesAndLookRoundTrip() {
        var ranks = SettlementSettings.parseRanks(List.of("90=&6S|image=ns:textures/s.png", "50=|image=ns:b.png|size=96", "0=C"));
        assertEquals(new SettlementSettings.Rank(90, "&6S", "ns:textures/s.png", SettlementSettings.DEFAULT_BADGE), ranks.get(0));
        assertEquals(96, ranks.get(1).size());
        assertEquals("", ranks.get(1).name());
        assertEquals(0, ranks.get(2).size(), "no image = no badge size");
        var s = new SettlementSettings("T", List.of(), List.of(), ranks, true, true, "neon", "ns:bg.png", ClusterStyle.MODE_TILE);
        assertEquals(ranks, SettlementSettings.parseRanks(s.rankLines()), "editor lines read back the same");
        assertEquals(s, ScoringNbt.readSettings(ScoringNbt.write(Map.of(), s, net.minecraft.nbt.CompoundTag::new)));
        assertEquals("credits", new SettlementSettings("T", null, null, null, true, true, "bogus", null, 9).theme(), "unknown theme falls back");
        assertEquals(ranks.get(1), s.rankOf(60));
    }

    @Test
    void imageLines() {
        var i = SettlementSettings.ImageLine.parse(" {image:ns:textures/a.png width:64 height:32 align:left} ");
        assertEquals(new SettlementSettings.ImageLine("ns:textures/a.png", 64, 32, SettlementSettings.ImageLine.LEFT), i);
        assertEquals(new SettlementSettings.ImageLine("ns:a.png", 0, 0, SettlementSettings.ImageLine.CENTER),
                SettlementSettings.ImageLine.parse("{image:ns:a.png width:x}"));
        assertNull(SettlementSettings.ImageLine.parse("text {image:ns:a.png}"), "only whole lines are images");
        assertNull(SettlementSettings.ImageLine.parse("{lang.key}"));
        assertNull(SettlementSettings.ImageLine.parse("{image:}"));
    }
}
