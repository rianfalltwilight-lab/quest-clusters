package com.questclusters.editor.data;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class CanvasAlignTest {
    @Test
    void alignEdgesAndCentresWithMixedSizes() {
        var b1 = new CanvasAlign.Box(1L, 2.0, 4.0, 1.0, 1.0); // left=1.5, right=2.5, top=3.5, bottom=4.5
        var b2 = new CanvasAlign.Box(2L, 6.0, 8.0, 2.0, 2.0); // left=5.0, right=7.0, top=7.0, bottom=9.0
        List<CanvasAlign.Box> sel = List.of(b1, b2);

        // Align Left -> minLeft = 1.5, so b2.x -> 1.5 + 1.0 = 2.5
        Map<Long, CanvasAlign.Move> left = toMap(CanvasAlign.apply(CanvasAlign.ALIGN_LEFT, sel, 0.5));
        assertFalse(left.containsKey(1L));
        assertEquals(2.5, left.get(2L).x(), 1e-5);

        // Align Right -> maxRight = 7.0, so b1.x -> 7.0 - 0.5 = 6.5
        Map<Long, CanvasAlign.Move> right = toMap(CanvasAlign.apply(CanvasAlign.ALIGN_RIGHT, sel, 0.5));
        assertEquals(6.5, right.get(1L).x(), 1e-5);

        // Align Horizontal Centre -> (1.5 + 7.0) / 2 = 4.25
        Map<Long, CanvasAlign.Move> cx = toMap(CanvasAlign.apply(CanvasAlign.ALIGN_CENTER_X, sel, 0.5));
        assertEquals(4.25, cx.get(1L).x(), 1e-5);
        assertEquals(4.25, cx.get(2L).x(), 1e-5);

        // Align Top -> minTop = 3.5, so b2.y -> 3.5 + 1.0 = 4.5
        Map<Long, CanvasAlign.Move> top = toMap(CanvasAlign.apply(CanvasAlign.ALIGN_TOP, sel, 0.5));
        assertEquals(4.5, top.get(2L).y(), 1e-5);

        // Align Bottom -> maxBottom = 9.0, so b1.y -> 9.0 - 0.5 = 8.5
        Map<Long, CanvasAlign.Move> bottom = toMap(CanvasAlign.apply(CanvasAlign.ALIGN_BOTTOM, sel, 0.5));
        assertEquals(8.5, bottom.get(1L).y(), 1e-5);
    }

    @Test
    void distributeEqualEdgeGapsAndGridSnap() {
        // 3 boxes: left=[0..1], mid=[1.5..3.5] (width 2), right=[7..8] -> total span 8, widths 1+2+1=4 -> free 4 -> gap=2 each
        // mid should move to [3..5], i.e. x = 4.0
        var a = new CanvasAlign.Box(1L, 0.5, 0.0, 1.0, 1.0);
        var b = new CanvasAlign.Box(2L, 2.5, 0.0, 2.0, 1.0);
        var c = new CanvasAlign.Box(3L, 7.5, 0.0, 1.0, 1.0);
        var moves = toMap(CanvasAlign.apply(CanvasAlign.DISTRIBUTE_H, List.of(c, a, b), 0.5));
        assertEquals(1, moves.size());
        assertEquals(4.0, moves.get(2L).x(), 1e-3);

        // Grid snap
        var messy = List.of(
                new CanvasAlign.Box(10L, 1.13, -2.38, 1.0, 1.0),
                new CanvasAlign.Box(11L, 3.62, 0.49, 1.0, 1.0));
        var snapped = toMap(CanvasAlign.apply(CanvasAlign.SNAP_GRID, messy, 0.5));
        assertEquals(1.0, snapped.get(10L).x(), 1e-5);
        assertEquals(-2.5, snapped.get(10L).y(), 1e-5);
        assertEquals(3.5, snapped.get(11L).x(), 1e-5);
        assertEquals(0.5, snapped.get(11L).y(), 1e-5);
    }

    @Test
    void smartGuidesSnapToEdgesAndEqualIntervals() {
        var peerA = new CanvasAlign.Box(1L, 0.0, 0.0, 1.0, 1.0);
        var peerB = new CanvasAlign.Box(2L, 3.0, 0.0, 1.0, 1.0); // gap between A and B = 2.0
        List<CanvasAlign.Box> others = List.of(peerA, peerB);

        // Moving box at x=6.12, y=0.08 -> equal gap wants x=6.0 (dx=-0.12), centre Y wants y=0.0 (dy=-0.08)
        var moving = new CanvasAlign.Box(3L, 6.12, 0.08, 1.0, 1.0);
        var res = CanvasAlign.computeGuides(moving, others, 0.20, true);
        assertEquals(-0.12, res.dx(), 1e-3);
        assertEquals(-0.08, res.dy(), 1e-3);
        assertFalse(res.guides().isEmpty(), "horizontal centre guide detected");
        assertEquals(1, res.gaps().size(), "equal horizontal spacing detected");
        assertEquals(2.0, res.gaps().get(0).gap(), 1e-3);

        // Holding Alt (allowSnap = false) does not shift coordinates
        var bypass = CanvasAlign.computeGuides(moving, others, 0.20, false);
        assertEquals(0.0, bypass.dx(), 1e-6);
        assertEquals(0.0, bypass.dy(), 1e-6);
    }

    private static Map<Long, CanvasAlign.Move> toMap(List<CanvasAlign.Move> list) {
        return list.stream().collect(Collectors.toMap(CanvasAlign.Move::id, m -> m));
    }
}
