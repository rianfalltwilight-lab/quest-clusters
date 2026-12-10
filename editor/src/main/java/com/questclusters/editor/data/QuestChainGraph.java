package com.questclusters.editor.data;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java dependency lineage & actionable-frontier analyzer for Quest Chain Spotlight, the docked Quest Chain
 * navigation sidebar, and the in-game Dynamic Route Tracker HUD.
 * <p>
 * Safely handles diamond DAGs, cross-chapter dependencies, invisible quests, and accidental dependency cycles.
 */
public final class QuestChainGraph {

    /** Semantic role of a quest within the highlighted lineage. */
    public enum Role {
        /** The focused target quest itself. */
        TARGET(0xFFFFD86B, 5),
        /** Uncompleted upstream prerequisite whose own visible prerequisites are all completed — do this right now! */
        UPSTREAM_ACTIONABLE(0xFFFFB830, 4),
        /** Uncompleted upstream prerequisite waiting on earlier steps. */
        UPSTREAM_PENDING(0xFF38C8FF, 3),
        /** Downstream quest unlocked directly or transitively by completing the target. */
        DOWNSTREAM(0xFFC57BFF, 2),
        /** Already-completed upstream prerequisite. */
        UPSTREAM_DONE(0xFF3BD671, 1);

        private final int argb;
        private final int priority;

        Role(int argb, int priority) {
            this.argb = argb;
            this.priority = priority;
        }

        public int argb() {
            return argb;
        }

        public int priority() {
            return priority;
        }
    }

    /** Visual classification of a dependency connection line during Canvas Spotlight. */
    public enum EdgeKind {
        UPSTREAM_DONE(59, 214, 113),
        UPSTREAM_ACTIONABLE(255, 196, 54),
        UPSTREAM_PENDING(56, 200, 255),
        DOWNSTREAM(197, 123, 255),
        DIMMED(92, 98, 112);

        private final int r, g, b;

        EdgeKind(int r, int g, int b) {
            this.r = r;
            this.g = g;
            this.b = b;
        }

        public int r() {
            return r;
        }

        public int g() {
            return g;
        }

        public int b() {
            return b;
        }
    }

    /**
     * Lightweight immutable snapshot of one quest node in the book.
     *
     * @param id           quest ID
     * @param chapterId    owning chapter ID
     * @param dependencies direct prerequisite quest IDs (in any chapter)
     * @param completed    true if completed for the viewing player/team
     * @param visible      true if visible to the viewing player (always true in edit mode)
     * @param orderKey     deterministic tie-breaker (e.g. chapter index + canvas reading order)
     */
    public record Node(long id, long chapterId, List<Long> dependencies, boolean completed, boolean visible, double orderKey) {
        public Node(long id, long chapterId, List<Long> dependencies, boolean completed, boolean visible) {
            this(id, chapterId, dependencies, completed, visible, 0D);
        }
    }

    /** Computed lineage snapshot around {@code targetId}. */
    public record Snapshot(
            long targetId,
            boolean fullChain,
            Map<Long, Node> graph,
            Map<Long, Role> roles,
            Map<Long, Integer> stepNumbers,
            List<Long> actionableIds,
            List<Long> orderedUpstream,
            List<Long> orderedDownstream,
            int completedUpstream,
            int totalUpstream
    ) {
        public Role roleOf(long questId) {
            return roles.get(questId);
        }

        public boolean contains(long questId) {
            return roles.containsKey(questId);
        }

        public int stepOf(long questId) {
            return stepNumbers.getOrDefault(questId, 0);
        }

        /**
         * Highest-priority role among a group of quest IDs (e.g., members hidden inside a collapsed cluster box),
         * or {@code null} if none of the quests belong to the active chain.
         */
        public Role highestRole(Collection<Long> questIds) {
            Role best = null;
            for (long qid : questIds) {
                Role r = roles.get(qid);
                if (r != null && (best == null || r.priority() > best.priority())) {
                    best = r;
                }
            }
            return best;
        }

        /**
         * Classifies a connection between {@code questA} and {@code questB} (order-independent: checks which side
         * lists the other as a prerequisite).
         */
        public EdgeKind classifyEdge(long questA, long questB) {
            if (questA == 0L || questB == 0L || questA == questB) return EdgeKind.DIMMED;
            Node na = graph.get(questA);
            Node nb = graph.get(questB);
            if (na == null || nb == null) return EdgeKind.DIMMED;

            if (nb.dependencies().contains(questA)) {
                EdgeKind k = classifyDirected(questA, questB);
                if (k != EdgeKind.DIMMED) return k;
            }
            if (na.dependencies().contains(questB)) {
                return classifyDirected(questB, questA);
            }
            return EdgeKind.DIMMED;
        }

        private EdgeKind classifyDirected(long prereq, long dependent) {
            Role rPrereq = roles.get(prereq);
            Role rDep = roles.get(dependent);
            if (rPrereq == null || rDep == null) return EdgeKind.DIMMED;

            boolean depInUpstreamOrTarget = dependent == targetId || isUpstreamRole(rDep);
            boolean prereqInUpstream = isUpstreamRole(rPrereq);
            if (depInUpstreamOrTarget && prereqInUpstream && (fullChain || dependent == targetId)) {
                if (rPrereq == Role.UPSTREAM_DONE) return EdgeKind.UPSTREAM_DONE;
                if (rPrereq == Role.UPSTREAM_ACTIONABLE) return EdgeKind.UPSTREAM_ACTIONABLE;
                return EdgeKind.UPSTREAM_PENDING;
            }

            boolean prereqInDownstreamOrTarget = prereq == targetId || rPrereq == Role.DOWNSTREAM;
            if (prereqInDownstreamOrTarget && rDep == Role.DOWNSTREAM && (fullChain || prereq == targetId)) {
                return EdgeKind.DOWNSTREAM;
            }
            return EdgeKind.DIMMED;
        }

        private static boolean isUpstreamRole(Role r) {
            return r == Role.UPSTREAM_DONE || r == Role.UPSTREAM_ACTIONABLE || r == Role.UPSTREAM_PENDING;
        }
    }

    private QuestChainGraph() {
    }

    /**
     * Computes the upstream prerequisite lineage, actionable frontier quests, topological step sequence, and
     * downstream unlock tree around {@code targetId}.
     */
    public static Snapshot analyze(Map<Long, Node> rawGraph, long targetId, boolean fullChain) {
        Node target = rawGraph.get(targetId);
        if (target == null || !target.visible()) {
            return new Snapshot(targetId, fullChain, Map.of(), Map.of(), Map.of(), List.of(), List.of(), List.of(), 0, 0);
        }

        // Filter to visible nodes only
        Map<Long, Node> graph = new LinkedHashMap<>(rawGraph.size());
        for (Node n : rawGraph.values()) {
            if (n.visible()) {
                graph.put(n.id(), n);
            }
        }

        // Build reverse adjacency (prereq -> list of visible dependents)
        Map<Long, List<Long>> dependents = new HashMap<>();
        for (Node n : graph.values()) {
            for (long depId : n.dependencies()) {
                if (depId != n.id() && graph.containsKey(depId)) {
                    dependents.computeIfAbsent(depId, k -> new ArrayList<>()).add(n.id());
                }
            }
        }

        // 1. Upstream BFS (prerequisites of target)
        Set<Long> upstreamSet = new LinkedHashSet<>();
        Deque<Long> queue = new ArrayDeque<>();
        for (long depId : target.dependencies()) {
            if (depId != targetId && graph.containsKey(depId) && upstreamSet.add(depId)) {
                if (fullChain) queue.add(depId);
            }
        }
        while (!queue.isEmpty()) {
            long curId = queue.poll();
            Node cur = graph.get(curId);
            if (cur == null) continue;
            for (long depId : cur.dependencies()) {
                if (depId != targetId && depId != curId && graph.containsKey(depId) && upstreamSet.add(depId)) {
                    queue.add(depId);
                }
            }
        }

        // 2. Topological sort of upstreamSet (roots first -> immediate prerequisites of target last)
        List<Long> orderedUpstream = topologicalSortUpstream(upstreamSet, graph);

        // 3. Classify upstream roles & count completions
        Map<Long, Role> roles = new LinkedHashMap<>();
        roles.put(targetId, Role.TARGET);

        int completedUpstream = 0;
        List<Long> actionable = new ArrayList<>();
        Map<Long, Integer> stepNumbers = new HashMap<>();

        for (int i = 0; i < orderedUpstream.size(); i++) {
            long uid = orderedUpstream.get(i);
            stepNumbers.put(uid, i + 1);
            Node u = graph.get(uid);
            if (u.completed()) {
                completedUpstream++;
                roles.put(uid, Role.UPSTREAM_DONE);
            } else if (areVisibleDependenciesCompleted(u, graph)) {
                roles.put(uid, Role.UPSTREAM_ACTIONABLE);
                actionable.add(uid);
            } else {
                roles.put(uid, Role.UPSTREAM_PENDING);
            }
        }

        // If every upstream prerequisite is already done (or target has none) and target itself is incomplete,
        // the target itself is the actionable next step!
        if (actionable.isEmpty() && !target.completed() && areVisibleDependenciesCompleted(target, graph)) {
            actionable.add(targetId);
        }

        // 4. Downstream BFS (quests unlocked by target; skip nodes already in upstream/target on cycles)
        List<Long> orderedDownstream = new ArrayList<>();
        Deque<Long> downQueue = new ArrayDeque<>();
        Comparator<Long> byOrder = Comparator.comparingDouble((Long id) -> graph.get(id).orderKey()).thenComparingLong(Long::longValue);

        List<Long> directKids = new ArrayList<>(dependents.getOrDefault(targetId, List.of()));
        directKids.sort(byOrder);
        for (long kid : directKids) {
            if (!roles.containsKey(kid)) {
                roles.put(kid, Role.DOWNSTREAM);
                orderedDownstream.add(kid);
                if (fullChain) downQueue.add(kid);
            }
        }
        while (!downQueue.isEmpty()) {
            long cur = downQueue.poll();
            List<Long> kids = new ArrayList<>(dependents.getOrDefault(cur, List.of()));
            kids.sort(byOrder);
            for (long kid : kids) {
                if (!roles.containsKey(kid)) {
                    roles.put(kid, Role.DOWNSTREAM);
                    orderedDownstream.add(kid);
                    downQueue.add(kid);
                }
            }
        }

        return new Snapshot(
                targetId,
                fullChain,
                Collections.unmodifiableMap(graph),
                Collections.unmodifiableMap(roles),
                Collections.unmodifiableMap(stepNumbers),
                List.copyOf(actionable),
                List.copyOf(orderedUpstream),
                List.copyOf(orderedDownstream),
                completedUpstream,
                orderedUpstream.size()
        );
    }

    private static boolean areVisibleDependenciesCompleted(Node node, Map<Long, Node> visibleGraph) {
        for (long depId : node.dependencies()) {
            if (depId == node.id()) continue;
            Node dep = visibleGraph.get(depId);
            if (dep != null && !dep.completed()) {
                return false;
            }
        }
        return true;
    }

    private static List<Long> topologicalSortUpstream(Set<Long> upstreamSet, Map<Long, Node> graph) {
        if (upstreamSet.isEmpty()) return List.of();
        Comparator<Long> byOrder = Comparator.comparingDouble((Long id) -> graph.get(id).orderKey()).thenComparingLong(Long::longValue);

        Map<Long, Integer> inDegree = new HashMap<>();
        Map<Long, List<Long>> outEdges = new HashMap<>();
        for (long id : upstreamSet) {
            inDegree.put(id, 0);
        }
        for (long id : upstreamSet) {
            Node n = graph.get(id);
            Set<Long> seenDeps = new HashSet<>();
            for (long dep : n.dependencies()) {
                if (dep != id && upstreamSet.contains(dep) && seenDeps.add(dep)) {
                    outEdges.computeIfAbsent(dep, k -> new ArrayList<>()).add(id);
                    inDegree.merge(id, 1, Integer::sum);
                }
            }
        }

        List<Long> ready = new ArrayList<>();
        for (var e : inDegree.entrySet()) {
            if (e.getValue() == 0) ready.add(e.getKey());
        }
        ready.sort(byOrder);

        List<Long> sorted = new ArrayList<>(upstreamSet.size());
        Set<Long> placed = new HashSet<>();
        while (!ready.isEmpty()) {
            long cur = ready.remove(0);
            if (!placed.add(cur)) continue;
            sorted.add(cur);
            List<Long> nexts = outEdges.getOrDefault(cur, List.of());
            boolean added = false;
            for (long nxt : nexts) {
                int rem = inDegree.merge(nxt, -1, Integer::sum);
                if (rem == 0) {
                    ready.add(nxt);
                    added = true;
                }
            }
            if (added) ready.sort(byOrder);
        }

        // Graceful fallback if the quest book contains a dependency cycle
        if (sorted.size() < upstreamSet.size()) {
            List<Long> rest = new ArrayList<>();
            for (long id : upstreamSet) {
                if (!placed.contains(id)) rest.add(id);
            }
            rest.sort(byOrder);
            sorted.addAll(rest);
        }
        return sorted;
    }
}
