import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;

/**
 * Exact optima for one-off (position-disjoint) occurrence selection, with no gap
 * and no span constraint — HAOP-Miner's own setting.
 *
 * <p>Deliberately standalone. The project's enumerator and window dynamic
 * program are built for a bounded span, and the whole point of this comparison is
 * the unbounded case; reusing them would either not apply, or would make the
 * oracle agree with the method for reasons of shared code rather than of truth.
 * Occurrences are enumerated here as all strictly increasing tuples spelling the
 * pattern, which under no constraints is the definition itself.
 *
 * <h2>Why the state is a position mask</h2>
 * Which occurrences remain available depends only on <b>which positions have been
 * consumed</b>, never on the order they were consumed in or on how far down an
 * occurrence list the search has walked. So the exact optimum satisfies
 * {@code g(used) = max(0, max over disjoint o of value(o) + g(used | mask(o)))},
 * memoised on the mask alone. That is exact by the same argument as the window
 * dynamic program, needs no bound and no incumbent, and visits at most one state
 * per reachable subset of positions. A branch-and-bound over the occurrence list
 * was written first and discarded: its optimistic bound is the sum of all
 * remaining weights, which prunes almost nothing, so it degenerates to enumerating
 * subsets.
 *
 * <h2>Three optima, because two different questions are being asked</h2>
 * <ul>
 *   <li>{@code opt_count} — the largest number of pairwise position-disjoint
 *       occurrences. This is <b>Rf's own objective</b>: HAOP-Miner's average
 *       utility is {@code occnum × (Σ_j u(p_j))/|P|}, so with a per-item utility
 *       table every occurrence of a pattern carries the same value and maximising
 *       utility is exactly maximising the count. Comparing Rf against this says
 *       whether their heuristic solves their own problem.</li>
 *   <li>{@code opt_weight} — the largest total internal utility, the objective
 *       once positions carry quantities. A different problem.</li>
 *   <li>{@code opt_weight_among_max_count} — the largest internal utility
 *       attainable by a selection that is <em>also</em> of maximum cardinality,
 *       computed as the lexicographic optimum of (count, weight). The gap to
 *       {@code opt_weight} separates <em>existence</em> — is the weight optimum
 *       reachable without giving up count? — from <em>selection</em>, which is the
 *       decomposition SC4 already uses.</li>
 * </ul>
 *
 * <p>If the memo exceeds its budget the instance is reported {@code UNSOLVED} and
 * no number is printed for it. An oracle that quietly returned its best incumbent
 * would turn a timeout into a fabricated disagreement, which is the one failure
 * mode that would discredit the comparison.
 *
 * <p>Input, one instance per line:
 * {@code <instance_id> <sequence> <pattern> <q0,q1,...>}. Output:
 * {@code <id> <occurrences> <opt_count> <opt_weight> <opt_weight_among_max_count> <states>}.
 */
public final class HaopExact {

    /** Cap on memoised states per objective; exceeding it is reported, never rounded off. */
    private static final int STATE_BUDGET = 4_000_000;

    private record Occ(long mask, double weight) {
    }

    private List<Occ> occurrences;
    private final Map<Long, double[]> lexicographic = new HashMap<>();
    private final Map<Long, Double> weightOnly = new HashMap<>();
    private boolean exhausted;

    public static void main(String[] args) {
        Scanner scanner = new Scanner(System.in);
        StringBuilder out = new StringBuilder();
        while (scanner.hasNext()) {
            String id = scanner.next();
            String sequence = scanner.next();
            String pattern = scanner.next();
            double[] quantities = parseQuantities(scanner.next());

            if (quantities.length != sequence.length()) {
                throw new IllegalArgumentException("Instance " + id + ": " + quantities.length
                        + " quantities for a sequence of length " + sequence.length());
            }
            if (sequence.length() > 62) {
                throw new IllegalArgumentException("Instance " + id + ": the position set is held "
                        + "in a long, so sequences longer than 62 cannot be handled here.");
            }

            HaopExact solver = new HaopExact();
            solver.occurrences = enumerate(sequence, pattern, quantities);

            double[] tied = solver.lexicographicBest(0L);
            double weight = solver.maxWeight(0L);
            int states = solver.lexicographic.size() + solver.weightOnly.size();

            if (solver.exhausted) {
                out.append(id).append(' ').append(solver.occurrences.size())
                   .append(" UNSOLVED UNSOLVED UNSOLVED ").append(states).append('\n');
            } else {
                out.append(id).append(' ').append(solver.occurrences.size()).append(' ')
                   .append((int) Math.round(tied[0])).append(' ')
                   .append(String.format("%.6f", weight)).append(' ')
                   .append(String.format("%.6f", tied[1])).append(' ')
                   .append(states).append('\n');
            }
        }
        System.out.print(out);
    }

    /** Lexicographic optimum of (count, weight): maximum count, best weight among those. */
    private double[] lexicographicBest(long used) {
        if (exhausted) {
            return new double[] {0, 0};
        }
        double[] memoised = lexicographic.get(used);
        if (memoised != null) {
            return memoised;
        }
        if (lexicographic.size() >= STATE_BUDGET) {
            exhausted = true;
            return new double[] {0, 0};
        }
        // Reserve the state before recursing so the budget counts states in
        // progress; the placeholder is never read because a mask strictly grows.
        lexicographic.put(used, new double[] {0, 0});

        double bestCount = 0;
        double bestWeight = 0;
        for (Occ occurrence : occurrences) {
            if ((used & occurrence.mask()) != 0) {
                continue;
            }
            double[] rest = lexicographicBest(used | occurrence.mask());
            double count = 1 + rest[0];
            double weight = occurrence.weight() + rest[1];
            if (count > bestCount || (count == bestCount && weight > bestWeight)) {
                bestCount = count;
                bestWeight = weight;
            }
        }
        double[] best = {bestCount, bestWeight};
        lexicographic.put(used, best);
        return best;
    }

    /** Maximum total weight, with no constraint on how many occurrences are taken. */
    private double maxWeight(long used) {
        if (exhausted) {
            return 0;
        }
        Double memoised = weightOnly.get(used);
        if (memoised != null) {
            return memoised;
        }
        if (weightOnly.size() >= STATE_BUDGET) {
            exhausted = true;
            return 0;
        }
        weightOnly.put(used, 0.0);

        double best = 0;
        for (Occ occurrence : occurrences) {
            if ((used & occurrence.mask()) != 0) {
                continue;
            }
            best = Math.max(best, occurrence.weight() + maxWeight(used | occurrence.mask()));
        }
        weightOnly.put(used, best);
        return best;
    }

    /** All strictly increasing tuples spelling the pattern; no gap or span bound. */
    private static List<Occ> enumerate(String sequence, String pattern, double[] quantities) {
        List<Occ> found = new ArrayList<>();
        extend(sequence, pattern, quantities, new int[pattern.length()], 0, 0, found);
        return found;
    }

    private static void extend(String sequence, String pattern, double[] quantities,
                               int[] current, int depth, int from, List<Occ> found) {
        if (depth == pattern.length()) {
            long mask = 0;
            double weight = 0;
            for (int position : current) {
                mask |= 1L << position;
                weight += quantities[position];
            }
            found.add(new Occ(mask, weight));
            return;
        }
        for (int position = from; position < sequence.length(); position++) {
            if (sequence.charAt(position) == pattern.charAt(depth)) {
                current[depth] = position;
                extend(sequence, pattern, quantities, current, depth + 1, position + 1, found);
            }
        }
    }

    private static double[] parseQuantities(String field) {
        String[] tokens = field.split(",");
        double[] quantities = new double[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            quantities[i] = Double.parseDouble(tokens[i]);
        }
        return quantities;
    }
}
