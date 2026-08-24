import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;

/**
 * Exact optima for one-off occurrence selection under MAUE-Miner's constraint.
 *
 * <p>Their constraint is a bound on the distance between <b>consecutive</b>
 * matched positions, not a span: {@code time_ok} compares the timestamps of
 * {@code usearray[-1]} and the candidate, and their timestamps are a uniform ten
 * minutes apart, so the condition is {@code t_{j+1} − t_j ≤ maxtime/600}. There is
 * no bound on {@code t_m − t_1}. This is a different feasible set from
 * {@code HaopExact}, which is why that file is left untouched: SC14's artefacts
 * were produced by it and an oracle that changes under a later scenario stops
 * being a reference.
 *
 * <p>Same exactness argument as SC14's oracle. Which occurrences remain available
 * depends only on which positions have been consumed, so
 * {@code g(used) = max(0, max over disjoint o of value(o) + g(used | mask(o)))}
 * memoised on the position mask is exact, needs no bound and no incumbent.
 *
 * <p>Three optima per instance, for the same reason as SC14:
 * {@code opt_count} is <b>MAUE-Miner's own implicit objective</b> only in the
 * degenerate sense — their measure sums per-position utilities, so unlike
 * HAOP-Miner they are not maximising a count either; they are not maximising
 * anything, since {@code newsup} never sees the weights. Reporting count and
 * weight separately keeps those two failures apart: a count deficit says their
 * traversal leaves occurrences on the table, a weight deficit says it takes the
 * wrong ones.
 *
 * <p>Input: {@code <id> <sequence> <pattern> <q0,q1,...> <max_distance>}.
 * Output: {@code <id> <occurrences> <opt_count> <opt_weight> <opt_weight_among_max_count> <states>}.
 */
public final class MaueExact {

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
            int maxDistance = scanner.nextInt();

            if (quantities.length != sequence.length()) {
                throw new IllegalArgumentException("Instance " + id + ": " + quantities.length
                        + " quantities for a sequence of length " + sequence.length());
            }
            if (sequence.length() > 62) {
                throw new IllegalArgumentException("Instance " + id + ": the position set is held "
                        + "in a long, so sequences longer than 62 cannot be handled here.");
            }

            MaueExact solver = new MaueExact();
            solver.occurrences = enumerate(sequence, pattern, quantities, maxDistance);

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

    /** Increasing tuples spelling the pattern with every consecutive step within the bound. */
    private static List<Occ> enumerate(String sequence, String pattern,
                                       double[] quantities, int maxDistance) {
        List<Occ> found = new ArrayList<>();
        extend(sequence, pattern, quantities, maxDistance,
               new int[pattern.length()], 0, 0, found);
        return found;
    }

    private static void extend(String sequence, String pattern, double[] quantities,
                               int maxDistance, int[] current, int depth, int from,
                               List<Occ> found) {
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
        int highest = depth == 0
                ? sequence.length() - 1
                : Math.min(sequence.length() - 1, current[depth - 1] + maxDistance);
        for (int position = from; position <= highest; position++) {
            if (sequence.charAt(position) == pattern.charAt(depth)) {
                current[depth] = position;
                extend(sequence, pattern, quantities, maxDistance,
                       current, depth + 1, position + 1, found);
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
