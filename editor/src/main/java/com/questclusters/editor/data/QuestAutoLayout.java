package com.questclusters.editor.data;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java Sugiyama-style layered DAG topological auto-layout for quest selections and newly split Mod chapters.
 * <p>
 * Assigns cycle-safe longest-path topological tiers, minimizes edge crossings via barycenter sweeps, centers layers
 * cleanly along the secondary axis, snaps coordinates to {@code 0.25} canvas grid increments, and arranges isolated
 * standalone nodes neatly in a compact row below (or beside) the connected dependency graph.
 */
public final class QuestAutoLayout {
    /** Left-to-right tech tree (tier 0 on the left, advancing rightwards). */
    public static final int HORIZONTAL_LR = 0;
    /** Top-to-bottom flowchart (tier 0 at the top, advancing downwards). */
    public static final int VERTICAL_TB = 1;

    public static final double LAYER_PITCH = 2.5D;
    public static final double NODE_PITCH = 1.75D;

    /** Input node to lay out. {@code dependencies} may include external IDs outside the selection (ignored). */
    public record InputNode(long id, double x, double y, double width, double height, List<Long> dependencies) {
        public InputNode(long id, double x, double y, List<Long> dependencies) {
            this(id, x, y, 1.0D, 1.0D, dependencies);
        }
    }

    /** Computed target position for one node. */
    public record Placement(long id, double x, double y, int tier) {
    }

    private QuestAutoLayout() {
    }

    /**
     * Lays out {@code inputNodes} preserving the selection's current bounding-box center.
     */
    public static List<Placement> layoutKeepCenter(Collection<InputNode> inputNodes, int direction) {
        if (inputNodes == null || inputNodes.isEmpty()) return List.of();
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (InputNode n : inputNodes) {
            minX = Math.min(minX, n.x());
            maxX = Math.max(maxX, n.x());
            minY = Math.min(minY, n.y());
            maxY = Math.max(maxY, n.y());
        }
        return layoutCenteredAt(inputNodes, direction, snap((minX + maxX) * 0.5D), snap((minY + maxY) * 0.5D));
    }

    /**
     * Lays out {@code inputNodes} centered around {@code (centerX, centerY)}.
     */
    public static List<Placement> layoutCenteredAt(Collection<InputNode> inputNodes, int direction,
                                                   double centerX, double centerY) {
        if (inputNodes == null || inputNodes.isEmpty()) return List.of();
        Map<Long, InputNode> nodes = new LinkedHashMap<>();
        for (InputNode n : inputNodes) {
            nodes.put(n.id(), n);
        }
        if (nodes.size() == 1) {
            InputNode only = nodes.values().iterator().next();
            return List.of(new Placement(only.id(), snap(centerX), snap(centerY), 0));
        }

        // Build internal DAG edges (prereq -> dependent) restricted to nodes inside the selection
        Map<Long, List<Long>> parents = new HashMap<>();
        Map<Long, List<Long>> children = new HashMap<>();
        for (InputNode n : nodes.values()) {
            parents.put(n.id(), new ArrayList<>());
            children.put(n.id(), new ArrayList<>());
        }
        for (InputNode n : nodes.values()) {
            Set<Long> seen = new HashSet<>();
            for (long dep : n.dependencies()) {
                if (dep != n.id() && nodes.containsKey(dep) && seen.add(dep)) {
                    parents.get(n.id()).add(dep);
                    children.get(dep).add(n.id());
                }
            }
        }

        // Partition into connected DAG participants vs isolated standalone quests (0 internal parents and 0 internal children)
        List<Long> connected = new ArrayList<>();
        List<Long> isolated = new ArrayList<>();
        Comparator<Long> readingOrder = Comparator
                .comparingDouble((Long id) -> nodes.get(id).y())
                .thenComparingDouble(id -> nodes.get(id).x())
                .thenComparingLong(Long::longValue);

        for (long id : nodes.keySet()) {
            if (parents.get(id).isEmpty() && children.get(id).isEmpty()) {
                isolated.add(id);
            } else {
                connected.add(id);
            }
        }
        connected.sort(readingOrder);
        isolated.sort(readingOrder);

        Map<Long, double[]> rawCoords = new LinkedHashMap<>();
        Map<Long, Integer> tiers = new HashMap<>();

        double dagMaxSecondary = -Double.MAX_VALUE;
        double dagMinPrimary = 0D;

        if (!connected.isEmpty()) {
            // 1. Cycle-safe longest-path tier assignment
            assignTiers(connected, parents, children, readingOrder, tiers);
            int maxTier = 0;
            for (int t : tiers.values()) maxTier = Math.max(maxTier, t);

            List<List<Long>> layers = new ArrayList<>(maxTier + 1);
            for (int t = 0; t <= maxTier; t++) layers.add(new ArrayList<>());
            for (long id : connected) {
                layers.get(tiers.get(id)).add(id);
            }
            for (List<Long> layer : layers) layer.sort(readingOrder);

            // 2. Barycenter crossing reduction (2 forward + backward sweeps)
            for (int pass = 0; pass < 2; pass++) {
                for (int t = 1; t <= maxTier; t++) {
                    sortByNeighborBarycenter(layers.get(t), parents, layers, readingOrder);
                }
                for (int t = maxTier - 1; t >= 0; t--) {
                    sortByNeighborBarycenter(layers.get(t), children, layers, readingOrder);
                }
            }

            // 3. Coordinate assignment along (primary, secondary) axes
            for (int t = 0; t <= maxTier; t++) {
                List<Long> layer = layers.get(t);
                double primary = t * LAYER_PITCH;
                double span = (layer.size() - 1) * NODE_PITCH;
                for (int i = 0; i < layer.size(); i++) {
                    long id = layer.get(i);
                    double secondary = -span * 0.5D + i * NODE_PITCH;
                    rawCoords.put(id, toXY(direction, primary, secondary));
                    dagMaxSecondary = Math.max(dagMaxSecondary, secondary);
                }
            }
        }

        // 4. Arrange isolated quests in a clean grid below (or to the right of) the connected DAG
        if (!isolated.isEmpty()) {
            int cols = Math.max(2, (int) Math.ceil(Math.sqrt(isolated.size() * 1.5D)));
            double startSecondary = connected.isEmpty() ? 0D : (dagMaxSecondary + NODE_PITCH * 1.5D);
            for (int idx = 0; idx < isolated.size(); idx++) {
                long id = isolated.get(idx);
                int col = idx % cols;
                int row = idx / cols;
                double p = dagMinPrimary + col * (NODE_PITCH * 1.15D);
                double s = startSecondary + row * NODE_PITCH;
                rawCoords.put(id, toXY(direction, p, s));
                tiers.put(id, 0);
            }
        }

        // 5. Translate raw layout so its bounding-box center lands at (centerX, centerY), snapped to 0.25 grid
        double rMinX = Double.MAX_VALUE, rMinY = Double.MAX_VALUE, rMaxX = -Double.MAX_VALUE, rMaxY = -Double.MAX_VALUE;
        for (double[] xy : rawCoords.values()) {
            rMinX = Math.min(rMinX, xy[0]);
            rMaxX = Math.max(rMaxX, xy[0]);
            rMinY = Math.min(rMinY, xy[1]);
            rMaxY = Math.max(rMaxY, xy[1]);
        }
        double dx = centerX - (rMinX + rMaxX) * 0.5D;
        double dy = centerY - (rMinY + rMaxY) * 0.5D;

        List<Placement> out = new ArrayList<>(nodes.size());
        for (long id : nodes.keySet()) {
            double[] xy = rawCoords.get(id);
            out.add(new Placement(id, snap(xy[0] + dx), snap(xy[1] + dy), tiers.getOrDefault(id, 0)));
        }
        return out;
    }

    private static void assignTiers(List<Long> connected,
                                    Map<Long, List<Long>> parents,
                                    Map<Long, List<Long>> children,
                                    Comparator<Long> tieBreaker,
                                    Map<Long, Integer> tiers) {
        Map<Long, Integer> inDeg = new HashMap<>();
        for (long id : connected) {
            inDeg.put(id, parents.get(id).size());
            tiers.put(id, 0);
        }
        List<Long> ready = new ArrayList<>();
        for (long id : connected) {
            if (inDeg.get(id) == 0) ready.add(id);
        }
        ready.sort(tieBreaker);

        Set<Long> placed = new HashSet<>();
        while (placed.size() < connected.size()) {
            if (ready.isEmpty()) {
                // Break dependency cycle deterministically by picking unplaced node with smallest remaining in-degree
                long best = -1L;
                int bestDeg = Integer.MAX_VALUE;
                for (long id : connected) {
                    if (!placed.contains(id) && inDeg.get(id) < bestDeg) {
                        bestDeg = inDeg.get(id);
                        best = id;
                    }
                }
                ready.add(best);
            }
            long cur = ready.remove(0);
            if (!placed.add(cur)) continue;
            int curTier = tiers.get(cur);
            boolean added = false;
            for (long kid : children.get(cur)) {
                if (!placed.contains(kid)) {
                    tiers.put(kid, Math.max(tiers.get(kid), curTier + 1));
                    int rem = inDeg.merge(kid, -1, Integer::sum);
                    if (rem <= 0) {
                        ready.add(kid);
                        added = true;
                    }
                }
            }
            if (added) ready.sort(tieBreaker);
        }
    }

    private static void sortByNeighborBarycenter(List<Long> layer,
                                                 Map<Long, List<Long>> adj,
                                                 List<List<Long>> allLayers,
                                                 Comparator<Long> fallback) {
        if (layer.size() <= 1) return;
        Map<Long, Integer> posInLayer = new HashMap<>();
        for (List<Long> l : allLayers) {
            for (int i = 0; i < l.size(); i++) {
                posInLayer.put(l.get(i), i);
            }
        }
        Map<Long, Double> score = new HashMap<>();
        for (int idx = 0; idx < layer.size(); idx++) {
            long id = layer.get(idx);
            List<Long> neighbors = adj.getOrDefault(id, List.of());
            double sum = 0D;
            int cnt = 0;
            for (long nb : neighbors) {
                Integer p = posInLayer.get(nb);
                if (p != null) {
                    sum += p;
                    cnt++;
                }
            }
            score.put(id, cnt > 0 ? (sum / cnt) : (double) idx);
        }
        layer.sort(Comparator.comparingDouble((Long id) -> score.get(id)).thenComparing(fallback));
    }

    private static double[] toXY(int direction, double primary, double secondary) {
        return direction == VERTICAL_TB
                ? new double[]{secondary, primary}
                : new double[]{primary, secondary};
    }

    private static double snap(double v) {
        return Math.round(v * 4.0D) / 4.0D;
    }
}
