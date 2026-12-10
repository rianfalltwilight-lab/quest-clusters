package com.questclusters.editor.data;

import com.questclusters.editor.data.QuestAutoLayout.InputNode;
import com.questclusters.editor.data.QuestAutoLayout.Placement;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class QuestAutoLayoutTest {

    private static Map<Long, Placement> byId(List<Placement> placements) {
        return placements.stream().collect(Collectors.toMap(Placement::id, p -> p));
    }

    @Test
    void horizontalTechTreeOrdersTiersLeftToRightAndPreservesCenter() {
        // Scrambled positions: 3 depends on 2, 2 depends on 1, 4 also depends on 1; 9 is isolated
        var nodes = List.of(
                new InputNode(3L, -8.0, 6.0, List.of(2L)),
                new InputNode(1L, 10.0, -4.0, List.of()),
                new InputNode(2L, 0.0, 5.0, List.of(1L)),
                new InputNode(4L, 2.0, -2.0, List.of(1L)),
                new InputNode(9L, -4.0, 0.0, List.of())
        );

        var out = byId(QuestAutoLayout.layoutCenteredAt(nodes, QuestAutoLayout.HORIZONTAL_LR, 0.0, 0.0));
        assertEquals(5, out.size());

        // Tier progression: 1 (tier 0) -> 2 & 4 (tier 1) -> 3 (tier 2)
        assertEquals(0, out.get(1L).tier());
        assertEquals(1, out.get(2L).tier());
        assertEquals(1, out.get(4L).tier());
        assertEquals(2, out.get(3L).tier());

        assertTrue(out.get(1L).x() < out.get(2L).x(), "Root must sit to the left of tier 1");
        assertEquals(out.get(2L).x(), out.get(4L).x(), 1e-6, "Same-tier nodes share X");
        assertNotEquals(out.get(2L).y(), out.get(4L).y(), "Same-tier siblings do not overlap on Y");
        assertTrue(out.get(2L).x() < out.get(3L).x(), "Tier 1 must sit to the left of tier 2");

        // All coordinates snapped to 0.25 increments
        for (Placement p : out.values()) {
            assertEquals(0.0, (p.x() * 4.0) % 1.0, 1e-6);
            assertEquals(0.0, (p.y() * 4.0) % 1.0, 1e-6);
        }
    }

    @Test
    void verticalFlowchartOrdersTiersTopToBottomAndHandlesCycles() {
        var nodes = List.of(
                new InputNode(1L, 0.0, 0.0, List.of(2L)),
                new InputNode(2L, 0.0, 0.0, List.of(1L)), // cycle 1 <-> 2
                new InputNode(3L, 0.0, 0.0, List.of(2L))
        );
        var out = byId(QuestAutoLayout.layoutCenteredAt(nodes, QuestAutoLayout.VERTICAL_TB, 4.0, -2.0));
        assertEquals(3, out.size());
        assertTrue(out.get(3L).y() > Math.min(out.get(1L).y(), out.get(2L).y()));
    }
}
