package com.questclusters.editor.data;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LinePresetTest {
    private static final LinePreset CHAIN = new LinePreset("a1", "Chain", "minecraft:block/chain");
    private static final LinePreset ROPE = new LinePreset("b2", "Rope", "mymod:textures/gui/rope.png");

    @Test
    void bookAndChapterFilesRoundTrip() {
        BookExtras b = new BookExtras();
        b.linePresets.addAll(List.of(CHAIN, ROPE));
        ChapterExtras c = b.editChapter(7);
        c.linePreset = "a1";
        c.nodeLinePresets.put("q:00000000000000D5", "b2");

        BookExtras back = new BookExtras();
        ExtrasNbt.readBook(ExtrasNbt.writeBook(b, CompoundTag::new), back);
        assertEquals(List.of(CHAIN, ROPE), back.linePresets);
        ExtrasNbt.readChapter(ExtrasNbt.writeChapter(7, c, Map.of(), List.of(), CompoundTag::new), back);
        assertEquals("a1", back.chapter(7).linePreset);
        assertEquals("b2", back.chapter(7).presetFor("q:00000000000000D5"));
        assertEquals("a1", back.chapter(7).presetFor("q:0000000000000001"), "other nodes use the chapter default");
        assertEquals(ROPE, back.preset("b2"));
        assertNull(back.preset("gone"));
    }

    @Test
    void chapterWithOnlyAPresetIsKept() {
        ChapterExtras c = new ChapterExtras();
        c.linePreset = "a1";
        assertFalse(c.isEmpty());
        assertEquals("a1", c.copy().linePreset);
    }

    @Test
    void patchCarriesPresetsAndUndoes() {
        BookExtras b = new BookExtras();
        b.linePresets.add(CHAIN);
        EditorPatch p = new EditorPatch();
        p.presets = List.of(CHAIN, ROPE);
        EditorPatch wire = EditorPatch.read(p.write());
        assertNotNull(wire);
        EditorPatch undo = wire.snapshot(b);
        wire.applyTo(b);
        assertEquals(List.of(CHAIN, ROPE), b.linePresets);
        EditorPatch.read(undo.write()).applyTo(b);
        assertEquals(List.of(CHAIN), b.linePresets);
    }

    @Test
    void invalidPresetsAreDropped() {
        EditorPatch p = new EditorPatch();
        p.presets = List.of(new LinePreset("BAD ID", "x", "a:b.png"), new LinePreset("ok", "x".repeat(65), "a:b.png"),
                CHAIN, new LinePreset("a1", "Duplicate id", "a:b.png"));
        EditorPatch wire = EditorPatch.read(p.write());
        assertNotNull(wire);
        assertEquals(List.of(CHAIN), wire.presets);
    }

    @Test
    void scrollSpeedStoredAndBounded() {
        BookExtras b = new BookExtras();
        b.linePresets.add(new LinePreset("f1", "Flow", "a:x.png", -2.5F));
        BookExtras back = new BookExtras();
        ExtrasNbt.readBook(ExtrasNbt.writeBook(b, CompoundTag::new), back);
        assertEquals(-2.5F, back.linePresets.get(0).scroll());
        assertFalse(new LinePreset("f2", "Too fast", "a:x.png", 21F).isValid());
        assertFalse(new LinePreset("f3", "NaN", "a:x.png", Float.NaN).isValid());
        assertTrue(new LinePreset("f4", "Gif", "a:textures/gui/fire.gif", 1F).isValid());
    }

    @Test
    void colourAndWidthStoredAndBounded() {
        BookExtras b = new BookExtras();
        b.linePresets.add(new LinePreset("c1", "Red thick", "a:x.png", 0F, 0xFFFF0000, 2.5F));
        b.linePresets.add(new LinePreset("c2", "Default", "a:x.png"));
        CompoundTag t = ExtrasNbt.writeBook(b, CompoundTag::new);
        assertFalse(t.getList("line_presets", 10).getCompound(1).contains("color"), "defaults are not written");
        BookExtras back = new BookExtras();
        ExtrasNbt.readBook(t, back);
        assertEquals(0xFFFF0000, back.linePresets.get(0).color());
        assertEquals(2.5F, back.linePresets.get(0).width());
        assertEquals(LinePreset.WHITE, back.linePresets.get(1).color());
        assertEquals(1F, back.linePresets.get(1).width());
        assertFalse(new LinePreset("w1", "Too thin", "a:x.png", 0F, LinePreset.WHITE, 0.1F).isValid());
        assertFalse(new LinePreset("w2", "Too thick", "a:x.png", 0F, LinePreset.WHITE, 5F).isValid());
        var renamed = back.linePresets.get(0).withName("Renamed").withTexture("a:y.png");
        assertEquals(0xFFFF0000, renamed.color(), "edits keep the look");
        assertEquals(2.5F, renamed.width());
    }

    @Test
    void routingModesAndPolylineGeometry() {
        BookExtras b = new BookExtras();
        b.linePresets.add(new LinePreset("r0", "Default straight", ""));
        b.linePresets.add(new LinePreset("r1", "Bezier flow", "a:x.png", 1.5F, 0xFF00FFFF, 1.25F, LinePreset.ROUTING_BEZIER));
        b.linePresets.add(new LinePreset("r2", "Ortho", "", 0F, LinePreset.WHITE, 1F, LinePreset.ROUTING_ORTHOGONAL));
        b.linePresets.add(new LinePreset("r3", "Arc", "a:x.png", 0F, LinePreset.WHITE, 1F, LinePreset.ROUTING_ARC));

        CompoundTag tag = ExtrasNbt.writeBook(b, CompoundTag::new);
        assertFalse(tag.getList("line_presets", 10).getCompound(0).contains("routing"), "default straight omits routing key");
        assertEquals("bezier", tag.getList("line_presets", 10).getCompound(1).getString("routing"));

        BookExtras back = new BookExtras();
        ExtrasNbt.readBook(tag, back);
        assertEquals(b.linePresets, back.linePresets);
        assertEquals(LinePreset.ROUTING_STRAIGHT, new LinePreset("rx", "Fallback", "", 0F, LinePreset.WHITE, 1F, "bogus").routing());

        double chord = Math.hypot(120D, 80D);
        for (String mode : LinePreset.ROUTINGS) {
            double[] pts = LineRouting.buildPath(10D, 20D, 130D, 100D, mode, 0D, 0D);
            assertTrue(pts.length >= 4 && pts.length % 2 == 0);
            assertEquals(10D, pts[0], 1e-5);
            assertEquals(20D, pts[1], 1e-5);
            assertEquals(130D, pts[pts.length - 2], 1e-5);
            assertEquals(100D, pts[pts.length - 1], 1e-5);
            double arc = LineRouting.arcLength(pts);
            if (LinePreset.ROUTING_STRAIGHT.equals(mode)) {
                assertEquals(chord, arc, 1e-5);
            } else {
                assertTrue(pts.length >= 16, mode + " subdivides smoothly");
                assertTrue(arc > chord + 1D, mode + " arc length exceeds straight chord");
            }
            double[] trimmed = LineRouting.buildPath(10D, 20D, 130D, 100D, mode, 8D, 8D);
            assertEquals(arc - 16D, LineRouting.arcLength(trimmed), 0.25D, mode + " endpoint trim shortens arc cleanly");
        }
    }
}
