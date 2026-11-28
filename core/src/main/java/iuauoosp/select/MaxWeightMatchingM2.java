// SPDX-License-Identifier: MIT
package iuauoosp.select;

import iuauoosp.model.Occurrence;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Exact fast path for patterns of length two.
 *
 * <p>With m = 2 every occurrence is a pair of positions, so a set of pairwise
 * position-disjoint occurrences is exactly a <em>matching</em> in the graph
 * whose vertices are the positions of the sequence and whose edges are the valid
 * occurrences, weighted by ou. WMNOS therefore reduces to maximum weight
 * matching, with no dependence on the span bound at all — which is what makes
 * this worth having next to {@link WmnosWindowDP}, whose cost carries a factor
 * exponential in the number of positions tracked inside the window. The
 * length-two level is also the most populated level of pattern growth.
 *
 * <p><b>Bipartite or not.</b> When the two pattern items differ, no position can
 * serve as both endpoints, so the graph is bipartite and successive shortest
 * augmenting paths solve it. When the two items coincide, as in the pattern
 * {@code A A}, a position can play either role and the graph is general, which
 * needs a blossom algorithm. Rather than assume the easy case, this class
 * <em>tests</em> it: if any position occurs both as a start and as an end, the
 * bipartition does not exist and the call is delegated to the exact fallback.
 * The test is on the data, not on the pattern, so it cannot be fooled by a
 * pattern whose two items happen to differ while the positions still overlap.
 *
 * <p><b>Why it is an ablation flag and not a selector.</b> Both this class and
 * the fallback are exact, so switching the fast path on or off changes running
 * time and nothing else. The top-k set must come out bit-identical, and the
 * runner asserts that by comparing result checksums. Changing the <em>selector</em>,
 * by contrast, changes the answer and belongs to the method-comparison table.
 *
 * <p>Augmentation stops as soon as the best remaining augmenting path would not
 * increase the total weight. Maximum weight matching is wanted here, not maximum
 * cardinality matching: taking one more occurrence is only worth it if it does
 * not displace more utility than it brings.
 */
public final class MaxWeightMatchingM2 implements OccurrenceSelector {

    private final OccurrenceSelector fallback;

    public MaxWeightMatchingM2(OccurrenceSelector fallback) {
        if (!fallback.isExact()) {
            throw new IllegalArgumentException(
                    "The fast path may only fall back on an exact selector, otherwise switching it "
                            + "off would change the result and it would not be an ablation flag. Got: "
                            + fallback.name());
        }
        this.fallback = fallback;
    }

    @Override
    public String name() {
        return "matching-m2";
    }

    @Override
    public boolean isExact() {
        return true;
    }

    /** True when this instance can handle the input itself rather than delegating. */
    public static boolean applies(List<Occurrence> occurrences) {
        if (occurrences.isEmpty()) {
            return false;
        }
        for (Occurrence o : occurrences) {
            if (o.positions().length != 2) {
                return false;
            }
        }
        return isBipartite(occurrences);
    }

    private static boolean isBipartite(List<Occurrence> occurrences) {
        java.util.Set<Integer> starts = new java.util.HashSet<>();
        for (Occurrence o : occurrences) {
            starts.add(o.start());
        }
        for (Occurrence o : occurrences) {
            if (starts.contains(o.end())) {
                return false;
            }
        }
        return true;
    }

    @Override
    public SelectionResult select(List<Occurrence> occurrences, boolean countCrossingPairs) {
        if (occurrences.isEmpty()) {
            return SelectionResult.empty();
        }
        if (!applies(occurrences)) {
            return fallback.select(occurrences, countCrossingPairs);
        }

        // Built with explicit puts rather than computeIfAbsent: a mapping
        // function that reads the map it is updating is not defined behaviour.
        Map<Integer, Integer> leftIndex = new HashMap<>();
        Map<Integer, Integer> rightIndex = new HashMap<>();
        for (Occurrence o : occurrences) {
            if (!leftIndex.containsKey(o.start())) {
                leftIndex.put(o.start(), leftIndex.size());
            }
            if (!rightIndex.containsKey(o.end())) {
                rightIndex.put(o.end(), rightIndex.size());
            }
        }

        int leftCount = leftIndex.size();
        int rightCount = rightIndex.size();
        int source = leftCount + rightCount;
        int sink = source + 1;
        Network network = new Network(sink + 1, leftCount + rightCount + occurrences.size());

        for (int position : leftIndex.keySet()) {
            network.addEdge(source, leftIndex.get(position), 0.0, -1);
        }
        for (int position : rightIndex.keySet()) {
            network.addEdge(leftCount + rightIndex.get(position), sink, 0.0, -1);
        }
        for (int i = 0; i < occurrences.size(); i++) {
            Occurrence o = occurrences.get(i);
            // Negated weight: the flow solver minimises cost, so minimum cost is
            // maximum utility.
            network.addEdge(leftIndex.get(o.start()),
                    leftCount + rightIndex.get(o.end()),
                    -o.utility(),
                    i);
        }

        double totalUtility = -network.minCostFlowWhileNegative(source, sink);
        List<Integer> selected = network.saturatedOccurrences();

        long crossing = countCrossingPairs
                ? OccurrenceSelector.countCrossingCompatiblePairs(occurrences)
                : -1L;

        return new SelectionResult(
                totalUtility,
                selected.size(),
                List.copyOf(selected),
                OccurrenceSelector.maxUtility(occurrences),
                occurrences.size(),
                crossing,
                true);
    }

    /**
     * Unit-capacity min-cost flow by successive shortest paths.
     *
     * <p>Costs are negative on the occurrence edges, so the shortest path is
     * found with a queue-based Bellman-Ford rather than with Dijkstra. Each
     * augmentation pushes one unit, and the loop stops at the first path of
     * non-negative cost: successive path costs are non-decreasing, so nothing
     * later can improve the total either.
     */
    private static final class Network {

        private static final double EPSILON = 1e-12;

        private final int[] head;
        private final int[] next;
        private final int[] to;
        private final int[] capacity;
        private final double[] cost;
        private final int[] occurrenceOf;
        private int edgeCount;

        Network(int nodeCount, int edgeBudget) {
            head = new int[nodeCount];
            Arrays.fill(head, -1);
            int slots = 2 * edgeBudget;
            next = new int[slots];
            to = new int[slots];
            capacity = new int[slots];
            cost = new double[slots];
            occurrenceOf = new int[slots];
            Arrays.fill(occurrenceOf, -1);
        }

        void addEdge(int from, int target, double weight, int occurrenceIndex) {
            to[edgeCount] = target;
            capacity[edgeCount] = 1;
            cost[edgeCount] = weight;
            occurrenceOf[edgeCount] = occurrenceIndex;
            next[edgeCount] = head[from];
            head[from] = edgeCount++;

            to[edgeCount] = from;
            capacity[edgeCount] = 0;
            cost[edgeCount] = -weight;
            next[edgeCount] = head[target];
            head[target] = edgeCount++;
        }

        double minCostFlowWhileNegative(int source, int sink) {
            double total = 0.0;
            int nodeCount = head.length;
            double[] distance = new double[nodeCount];
            int[] arrivingEdge = new int[nodeCount];
            boolean[] queued = new boolean[nodeCount];

            while (true) {
                Arrays.fill(distance, Double.POSITIVE_INFINITY);
                Arrays.fill(arrivingEdge, -1);
                distance[source] = 0.0;

                java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
                queue.add(source);
                queued[source] = true;
                while (!queue.isEmpty()) {
                    int node = queue.poll();
                    queued[node] = false;
                    for (int edge = head[node]; edge != -1; edge = next[edge]) {
                        if (capacity[edge] <= 0) {
                            continue;
                        }
                        double candidate = distance[node] + cost[edge];
                        if (candidate < distance[to[edge]] - EPSILON) {
                            distance[to[edge]] = candidate;
                            arrivingEdge[to[edge]] = edge;
                            if (!queued[to[edge]]) {
                                queued[to[edge]] = true;
                                queue.add(to[edge]);
                            }
                        }
                    }
                }

                if (distance[sink] >= -EPSILON) {
                    // The cheapest remaining augmenting path would not add
                    // utility. Maximum weight, not maximum cardinality.
                    return total;
                }

                for (int node = sink; node != source; ) {
                    int edge = arrivingEdge[node];
                    capacity[edge] -= 1;
                    capacity[edge ^ 1] += 1;
                    node = to[edge ^ 1];
                }
                total += distance[sink];
            }
        }

        List<Integer> saturatedOccurrences() {
            List<Integer> selected = new ArrayList<>();
            for (int edge = 0; edge < edgeCount; edge += 2) {
                if (occurrenceOf[edge] >= 0 && capacity[edge] == 0) {
                    selected.add(occurrenceOf[edge]);
                }
            }
            selected.sort(Integer::compareTo);
            return selected;
        }
    }
}
