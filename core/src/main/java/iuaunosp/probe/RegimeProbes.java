package iuaunosp.probe;

import iuaunosp.index.PositionDictionary;
import iuaunosp.instrument.Counters;
import iuaunosp.model.Constraints;
import iuaunosp.model.Occurrence;
import iuaunosp.model.Pattern;
import iuaunosp.model.QDatabase;
import iuaunosp.model.QSequence;
import iuaunosp.occurrence.OccurrenceEnumerator;
import iuaunosp.select.ExhaustiveSelector;
import iuaunosp.select.GreedyEarliestFinish;
import iuaunosp.select.SelectionResult;
import iuaunosp.select.WmnosDP;
import iuaunosp.select.WmnosWindowDP;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Does this database, at these constraints, sit anywhere near the
 * regime where the contribution is observable?
 *
 * <p>A method whose own theory says it degenerates when occurrences cannot
 * compete has to check its own data for that condition and publish the numbers.
 * Otherwise a reviewer can apply the paper's own proposition to the paper's own
 * table.
 *
 * <p>The exact reference here is the sliding-window dynamic program, not the
 * exhaustive oracle. The oracle is exponential and cannot touch the instance
 * sizes real data produces; the window program is exact under bounded span and
 * is checked against the oracle on every instance small enough for the oracle to
 * run, so the reference is certified rather than assumed.
 */
public final class RegimeProbes {

    private final QDatabase db;
    private final PositionDictionary dictionary;
    private final Counters counters = new Counters();

    public RegimeProbes(QDatabase db) {
        this.db = db;
        this.dictionary = PositionDictionary.build(db);
    }

    /**
     * Probe 1 — constraint activity. If a constraint removes nothing at the
     * chosen setting, the run measures a different problem from the one stated.
     *
     * <p>The reference point is "span kept, gap wide open", not "no constraint at
     * all". A genuinely unconstrained enumeration is not a harder measurement, it
     * is an impossible one: on a seven-thousand-position sequence over a
     * four-letter alphabet the length-three occurrences number in the billions,
     * and the first attempt at this probe died of memory exhaustion there. Since
     * every constraint set under study keeps a finite span, bounding the
     * reference by that same span answers the same question — how much does the
     * gap remove, how much does the span lower bound remove — at a cost that
     * exists.
     */
    /**
     * Counting conflicting pairs is quadratic in the occurrence count, which is
     * unaffordable on a long sequence over a four-letter alphabet. Instances
     * above this size are skipped and counted; a coverage limit that is not
     * reported reads as full coverage.
     */
    public static final int DEFAULT_PAIR_COUNT_LIMIT = 3000;

    public Map<String, Object> constraintActivity(List<Pattern> patterns, Constraints constraints) {
        return constraintActivity(patterns, constraints, DEFAULT_PAIR_COUNT_LIMIT);
    }

    public Map<String, Object> constraintActivity(List<Pattern> patterns, Constraints constraints,
                                                  int pairCountLimit) {
        long unconstrained = 0;
        long gapOnly = 0;
        long full = 0;
        long conflictingPairs = 0;
        long totalPairs = 0;
        long pairCounted = 0;
        long pairSkipped = 0;

        Constraints noSpan = constraints.withoutMinSpan();
        // Widest gap that the span bound still permits, so this reference differs
        // from `noSpan` only in the gap and is finite by construction.
        Constraints spanOnly = new Constraints(0, constraints.spanMax(), 1, constraints.spanMax());
        for (Pattern p : patterns) {
            for (QSequence s : db.sequences()) {
                unconstrained += enumerate(p, s, spanOnly).size();
                gapOnly += enumerate(p, s, noSpan).size();
                List<Occurrence> occ = enumerate(p, s, constraints);
                full += occ.size();
                if (occ.size() > pairCountLimit) {
                    pairSkipped++;
                    continue;
                }
                pairCounted++;
                for (int i = 0; i < occ.size(); i++) {
                    for (int j = i + 1; j < occ.size(); j++) {
                        totalPairs++;
                        if (occ.get(i).sharesPositionWith(occ.get(j))) {
                            conflictingPairs++;
                        }
                    }
                }
            }
        }

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("occurrences_span_only", unconstrained);
        row.put("occurrences_gap_and_maxspan", gapOnly);
        row.put("occurrences_all_constraints", full);
        row.put("removed_by_gap_ratio", ratio(unconstrained - gapOnly, unconstrained));
        row.put("removed_by_minspan_ratio", ratio(gapOnly - full, unconstrained));
        row.put("conflicting_pair_ratio", ratio(conflictingPairs, totalPairs));
        row.put("pair_counted_instances", pairCounted);
        row.put("pair_skipped_instances", pairSkipped);
        row.put("pair_count_limit", pairCountLimit);
        return row;
    }

    /**
     * Probe 2 — utility heterogeneity. A coefficient of variation near zero means
     * occurrences of a pattern are interchangeable and the weighted problem has
     * collapsed back to counting whatever the constraints say.
     */
    public Map<String, Object> utilityHeterogeneity(List<Pattern> patterns, Constraints constraints) {
        List<Double> cvs = new ArrayList<>();
        for (Pattern p : patterns) {
            double sum = 0;
            double sumSq = 0;
            long n = 0;
            for (QSequence s : db.sequences()) {
                for (Occurrence o : enumerate(p, s, constraints)) {
                    sum += o.utility();
                    sumSq += o.utility() * o.utility();
                    n++;
                }
            }
            if (n < 2) {
                continue;
            }
            double mean = sum / n;
            double var = Math.max(0, sumSq / n - mean * mean);
            cvs.add(mean == 0 ? 0 : Math.sqrt(var) / mean);
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("patterns_measured", cvs.size());
        row.put("occurrence_utility_cv_median", median(cvs));
        row.put("occurrence_utility_cv_p90", percentile(cvs, 0.90));
        return row;
    }

    /**
     * Probe 3 — how far each selection rule is from the exact answer.
     *
     * <p>Three quantities that answer three different questions:
     * {@code delta_exact_vs_greedy} says whether exact selection buys anything on
     * this data; {@code delta_exact_vs_endpoint_dp} says how much the interval
     * recurrence loses by treating interleaving occurrences as conflicting; and
     * {@code interleaving_instance_ratio} says how often interleaving arises at
     * all. The oracle agreement count certifies the reference on the subset where
     * the oracle can run.
     */
    public Map<String, Object> selectionGaps(List<Pattern> patterns, Constraints constraints,
                                             int oracleLimit) {
        return selectionGaps(patterns, constraints, oracleLimit, DEFAULT_PAIR_COUNT_LIMIT);
    }

    public Map<String, Object> selectionGaps(List<Pattern> patterns, Constraints constraints,
                                             int oracleLimit, int pairCountLimit) {
        WmnosWindowDP exact = new WmnosWindowDP(constraints);
        WmnosDP endpointDp = new WmnosDP();
        GreedyEarliestFinish greedy = new GreedyEarliestFinish();
        ExhaustiveSelector oracle = new ExhaustiveSelector(oracleLimit);

        List<Double> vsGreedy = new ArrayList<>();
        List<Double> vsEndpoint = new ArrayList<>();
        long instancesSeen = 0;
        long instancesWithInterleaving = 0;
        long interleavingChecked = 0;
        long oracleChecked = 0;
        long oracleDisagreements = 0;
        long occurrenceTotal = 0;
        long occurrenceMax = 0;

        for (Pattern p : patterns) {
            for (QSequence s : db.sequences()) {
                List<Occurrence> occ = enumerate(p, s, constraints);
                if (occ.size() < 2) {
                    continue;
                }
                instancesSeen++;
                occurrenceTotal += occ.size();
                occurrenceMax = Math.max(occurrenceMax, occ.size());

                boolean countPairs = occ.size() <= pairCountLimit;
                SelectionResult best = exact.select(occ, countPairs);
                if (countPairs) {
                    interleavingChecked++;
                    if (best.crossingCompatiblePairs() > 0) {
                        instancesWithInterleaving++;
                    }
                }
                if (best.totalUtility() > 0) {
                    vsGreedy.add((best.totalUtility() - greedy.select(occ, false).totalUtility())
                            / best.totalUtility());
                    vsEndpoint.add((best.totalUtility() - endpointDp.select(occ, false).totalUtility())
                            / best.totalUtility());
                }
                if (occ.size() <= oracleLimit) {
                    oracleChecked++;
                    if (Math.abs(oracle.select(occ, false).totalUtility() - best.totalUtility()) > 1e-9) {
                        oracleDisagreements++;
                    }
                }
            }
        }

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("instances_seen", instancesSeen);
        row.put("occurrences_per_instance_mean", ratio(occurrenceTotal, instancesSeen));
        row.put("occurrences_per_instance_max", occurrenceMax);
        row.put("interleaving_instance_ratio", ratio(instancesWithInterleaving, interleavingChecked));
        row.put("interleaving_checked_instances", interleavingChecked);
        row.put("oracle_checked_instances", oracleChecked);
        row.put("oracle_disagreements", oracleDisagreements);
        row.put("delta_exact_vs_greedy_positive_ratio",
                ratio(vsGreedy.stream().filter(d -> d > 1e-12).count(), vsGreedy.size()));
        row.put("delta_exact_vs_greedy_median", median(vsGreedy));
        row.put("delta_exact_vs_greedy_p90", percentile(vsGreedy, 0.90));
        row.put("delta_exact_vs_greedy_max",
                vsGreedy.stream().mapToDouble(Double::doubleValue).max().orElse(0));
        row.put("delta_exact_vs_endpoint_dp_positive_ratio",
                ratio(vsEndpoint.stream().filter(d -> d > 1e-12).count(), vsEndpoint.size()));
        row.put("delta_exact_vs_endpoint_dp_median", median(vsEndpoint));
        return row;
    }

    /**
     * Probe 4 — size of the window state actually used.
     *
     * <p>The complexity of the exact solver is exponential in the number of
     * positions tracked inside the window, which is at most the span bound but is
     * usually far smaller. Reporting the span bound instead of the measured value
     * would overstate the cost by orders of magnitude, and rule 1.2.6 requires a
     * self-proved bound to be evaluated on the configuration actually run.
     */
    public Map<String, Object> windowStateSize(List<Pattern> patterns, Constraints constraints) {
        List<Double> maxima = new ArrayList<>();
        int overall = 0;
        for (Pattern p : patterns) {
            for (QSequence s : db.sequences()) {
                List<Occurrence> occ = enumerate(p, s, constraints);
                if (occ.isEmpty()) {
                    continue;
                }
                TreeSet<Integer> relevant = new TreeSet<>();
                for (Occurrence o : occ) {
                    for (int position : o.positions()) {
                        relevant.add(position);
                    }
                }
                int[] sorted = relevant.stream().mapToInt(Integer::intValue).toArray();
                int widest = 0;
                for (int i = 0; i < sorted.length; i++) {
                    int j = i;
                    while (j < sorted.length && sorted[j] - sorted[i] < constraints.spanMax()) {
                        j++;
                    }
                    widest = Math.max(widest, j - i);
                }
                maxima.add((double) widest);
                overall = Math.max(overall, widest);
            }
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("span_max_parameter", constraints.spanMax());
        row.put("tracked_positions_median", median(maxima));
        row.put("tracked_positions_p90", percentile(maxima, 0.90));
        row.put("tracked_positions_max", overall);
        return row;
    }

    private List<Occurrence> enumerate(Pattern p, QSequence s, Constraints c) {
        return new OccurrenceEnumerator(dictionary, c, true, counters).enumerate(p, s);
    }

    private static double ratio(long numerator, long denominator) {
        return denominator == 0 ? 0.0 : (double) numerator / denominator;
    }

    private static double median(List<Double> values) {
        return percentile(values, 0.5);
    }

    private static double percentile(List<Double> values, double q) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Double::compareTo);
        int idx = (int) Math.min(sorted.size() - 1L, Math.round(q * (sorted.size() - 1)));
        return sorted.get(idx);
    }
}
