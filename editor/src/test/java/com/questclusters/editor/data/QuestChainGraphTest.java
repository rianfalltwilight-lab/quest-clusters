package com.questclusters.editor.data;

import com.questclusters.editor.data.QuestChainGraph.EdgeKind;
import com.questclusters.editor.data.QuestChainGraph.Node;
import com.questclusters.editor.data.QuestChainGraph.Role;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class QuestChainGraphTest {

    private static Map<Long, Node> mapOf(Node... nodes) {
        Map<Long, Node> m = new LinkedHashMap<>();
        for (Node n : nodes) m.put(n.id(), n);
        return m;
    }

    @Test
    void diamondLineagePinpointsActionableFrontierAndDimsUnrelatedEdges() {
        // Root 1 (done) -> Branch 2 (actionable) & Branch 3 (done)
        // Branch 2 + Branch 3 -> Pre-target 4 (pending, waiting on 2) -> Target 5 -> Unlock 6 -> Unlock 7
        // Unrelated quest 9 -> Unlock 6 (cross-edge from outside chain must stay dimmed!)
        var graph = mapOf(
                new Node(1L, 10L, List.of(), true, true, 1.0),
                new Node(2L, 10L, List.of(1L), false, true, 2.0),
                new Node(3L, 10L, List.of(1L), true, true, 3.0),
                new Node(4L, 20L, List.of(2L, 3L), false, true, 4.0),
                new Node(5L, 20L, List.of(4L), false, true, 5.0),
                new Node(6L, 20L, List.of(5L, 9L), false, true, 6.0),
                new Node(7L, 30L, List.of(6L), false, true, 7.0),
                new Node(9L, 20L, List.of(), false, true, 9.0)
        );

        var snap = QuestChainGraph.analyze(graph, 5L, true);

        assertEquals(List.of(1L, 2L, 3L, 4L), snap.orderedUpstream());
        assertEquals(2, snap.completedUpstream());
        assertEquals(4, snap.totalUpstream());
        assertEquals(List.of(2L), snap.actionableIds(), "Only node 2 is ready to start right now");
        assertEquals(List.of(6L, 7L), snap.orderedDownstream());

        assertEquals(Role.UPSTREAM_DONE, snap.roleOf(1L));
        assertEquals(Role.UPSTREAM_ACTIONABLE, snap.roleOf(2L));
        assertEquals(Role.UPSTREAM_DONE, snap.roleOf(3L));
        assertEquals(Role.UPSTREAM_PENDING, snap.roleOf(4L));
        assertEquals(Role.TARGET, snap.roleOf(5L));
        assertEquals(Role.DOWNSTREAM, snap.roleOf(6L));
        assertEquals(Role.DOWNSTREAM, snap.roleOf(7L));
        assertNull(snap.roleOf(9L));

        assertEquals(1, snap.stepOf(1L));
        assertEquals(4, snap.stepOf(4L));

        // Edge classifications (order-independent)
        assertEquals(EdgeKind.UPSTREAM_DONE, snap.classifyEdge(1L, 2L));
        assertEquals(EdgeKind.UPSTREAM_ACTIONABLE, snap.classifyEdge(4L, 2L));
        assertEquals(EdgeKind.UPSTREAM_PENDING, snap.classifyEdge(4L, 5L));
        assertEquals(EdgeKind.DOWNSTREAM, snap.classifyEdge(5L, 6L));
        assertEquals(EdgeKind.DOWNSTREAM, snap.classifyEdge(7L, 6L));
        assertEquals(EdgeKind.DIMMED, snap.classifyEdge(9L, 6L), "Unrelated prerequisite into downstream node stays dimmed");

        // Collapsed cluster priority
        assertEquals(Role.UPSTREAM_ACTIONABLE, snap.highestRole(List.of(1L, 2L, 9L)));
        assertNull(snap.highestRole(List.of(9L)));
    }

    @Test
    void targetBecomesActionableOnceAllUpstreamPrerequisitesComplete() {
        var graph = mapOf(
                new Node(1L, 10L, List.of(), true, true, 1.0),
                new Node(2L, 10L, List.of(1L), true, true, 2.0),
                new Node(3L, 10L, List.of(2L), false, true, 3.0)
        );
        var snap = QuestChainGraph.analyze(graph, 3L, true);
        assertEquals(2, snap.completedUpstream());
        assertEquals(2, snap.totalUpstream());
        assertEquals(List.of(3L), snap.actionableIds());
    }

    @Test
    void oneHopModeLimitsHighlightToImmediateNeighborsAndDirectEdges() {
        var graph = mapOf(
                new Node(1L, 10L, List.of(), false, true, 1.0),
                new Node(2L, 10L, List.of(1L), false, true, 2.0),
                new Node(3L, 10L, List.of(2L), false, true, 3.0),
                new Node(4L, 10L, List.of(3L), false, true, 4.0),
                new Node(5L, 10L, List.of(4L), false, true, 5.0)
        );
        var snap = QuestChainGraph.analyze(graph, 3L, false);
        assertEquals(List.of(2L), snap.orderedUpstream());
        assertEquals(List.of(4L), snap.orderedDownstream());
        assertNull(snap.roleOf(1L));
        assertNull(snap.roleOf(5L));
        assertEquals(EdgeKind.UPSTREAM_PENDING, snap.classifyEdge(2L, 3L));
        assertEquals(EdgeKind.DOWNSTREAM, snap.classifyEdge(3L, 4L));
        assertEquals(EdgeKind.DIMMED, snap.classifyEdge(1L, 2L));
    }

    @Test
    void handlesDependencyCyclesAndInvisibleQuestsSafely() {
        var graph = mapOf(
                new Node(1L, 10L, List.of(2L), false, true, 1.0),
                new Node(2L, 10L, List.of(1L, 99L), false, true, 2.0),
                new Node(99L, 10L, List.of(), false, false, 0.5), // invisible
                new Node(3L, 10L, List.of(2L), false, true, 3.0)
        );
        var snap = QuestChainGraph.analyze(graph, 3L, true);
        assertEquals(2, snap.orderedUpstream().size());
        assertTrue(snap.orderedUpstream().containsAll(List.of(1L, 2L)));
        assertFalse(snap.contains(99L));
    }
}
