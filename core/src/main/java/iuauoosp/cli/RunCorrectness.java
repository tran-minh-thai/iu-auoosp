// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.OccurrenceEnumerator;
import iuauoosp.select.ExhaustiveSelector;
import iuauoosp.select.GreedyEarliestFinish;
import iuauoosp.select.SelectionResult;
import iuauoosp.select.WmnosDP;
import iuauoosp.bound.NoAuubBound1;
import iuauoosp.bound.NoAuubBound2;
import iuauoosp.occurrence.Carrier;
import iuauoosp.select.MaxWeightMatchingM2;
import iuauoosp.select.WmnosWindowDP;

import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Does the implementation compute what the paper defines?
 *
 * <h2>Why this needs to be a scenario and not only a unit test</h2>
 *
 * <p>The strongest correctness claim behind the exactness theorem — tens of thousands of
 * instances agreeing with an exhaustive oracle — lived only inside the test
 * suite. A test has no {@code run_id}, writes no {@code raw_results.csv}, and
 * cannot be re-read by {@code verify_numbers}, so the paper had a headline
 * number with no citable artifact behind it. the design calls the oracle a
 * mandatory artifact; this runner produces it.
 *
 * <h2>Four checks, deliberately different in kind</h2>
 *
 * <ol>
 *   <li><b>Value against an exhaustive oracle.</b> Every selection rule is scored
 *       against brute-force enumeration on instances small enough to enumerate.
 *       The two approximate rules are measured on the same population, so their
 *       disagreement rates are not a separate experiment with a separate
 *       sampling story.</li>
 *   <li><b>Certificate, not just value.</b> A solver returning the right number
 *       by luck would pass check 1. The reconstructed occurrence set is verified
 *       to be pairwise position-disjoint and to sum exactly to the reported
 *       value, so the algorithm has to produce a witness.</li>
 *   <li><b>The worked example S2</b> of , asserted rather than described:
 *       {@code A B B} with q = (1,1,9) is where maximum-cardinality and
 *       maximum-weight selection first part company.</li>
 *   <li><b>The retraction of S3</b> re-checked. The design claims {@code ABAB}
 *       can never favour one long occurrence over two short ones, by additivity.
 *       A claim that something is impossible is worth a measured row.</li>
 * </ol>
 *
 * <p>Instances for the independent ILP reference are written out here and solved
 * by {@code tools/oracle_ilp.py} through {@code tools/check_ilp.py}; a second solver in the same
 * language sharing the same helpers would not be independent.
 */
public final class RunCorrectness {

    private record Setting(String name, Constraints constraints, int alphabet,
                           int patternLength, int minLength, int maxLength) {
    }

    private static final List<Setting> SETTINGS = List.of(
            new Setting("m2-g02-s28", new Constraints(0, 2, 2, 8), 2, 2, 6, 14),
            new Setting("m2-g01-s23", new Constraints(0, 1, 2, 3), 2, 2, 6, 14),
            new Setting("m3-g02-s38", new Constraints(0, 2, 3, 8), 2, 3, 6, 14),
            new Setting("m3-g00-s34", new Constraints(0, 0, 3, 4), 2, 3, 6, 14),
            new Setting("m3-g05-s312", new Constraints(0, 5, 3, 12), 3, 3, 8, 16),
            new Setting("m4-g02-s410", new Constraints(0, 2, 4, 10), 2, 4, 8, 16));

    /** Internal utility of each position of a random instance: uniform on this range. */
    private static final int QUANTITY_MIN = 1;
    private static final int QUANTITY_MAX = 9;
    /** External utility of every item of a random instance. */
    private static final double EXTERNAL_UTILITY = 1.0;

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path outputDir = Path.of(parsed.get("out", "results"));
        int trialsPerSetting = parsed.getInt("trials", 4000);
        int oracleLimit = parsed.getInt("oracle-limit", 20);
        long seed = Long.parseLong(parsed.get("seed", "20260808"));

        RunMetadata metadata = RunMetadata.create("correctness", parsed.get("label", ""));
        metadata.put("trials_per_setting", trialsPerSetting);
        metadata.put("oracle_limit", oracleLimit);
        metadata.put("seed", seed);
        metadata.put("measures", "exactness against exhaustive enumeration; all figures machine-invariant");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        Path ilpInstances = runDir.resolve("ilp_instances.jsonl");
        int ilpExported = 0;

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("%-14s %9s %9s %11s %11s %11s %13s%n",
                "setting", "instances", "windowDP", "endpointDP", "greedy",
                "certificate", "occ/instance");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata);
             BufferedWriter ilp = Files.newBufferedWriter(ilpInstances)) {

            for (Setting setting : SETTINGS) {
                Random random = new Random(seed + setting.name().hashCode());
                WmnosWindowDP windowDp = new WmnosWindowDP(setting.constraints()).withReconstruction();
                WmnosDP endpointDp = new WmnosDP();
                GreedyEarliestFinish greedy = new GreedyEarliestFinish();
                ExhaustiveSelector oracle = new ExhaustiveSelector(oracleLimit + 4);

                long instances = 0;
                long windowDisagreements = 0;
                long endpointBelow = 0;
                long endpointAbove = 0;
                long greedyBelow = 0;
                long greedyAbove = 0;
                long certificateFailures = 0;
                long totalOccurrences = 0;
                double endpointRatioSum = 0;
                double greedyRatioSum = 0;
                long scored = 0;

                for (int trial = 0; trial < trialsPerSetting; trial++) {
                    List<Occurrence> occurrences =
                            randomInstance(random, setting, oracleLimit);
                    if (occurrences == null) {
                        continue;
                    }
                    instances++;
                    totalOccurrences += occurrences.size();

                    double exact = oracle.select(occurrences, false).totalUtility();
                    SelectionResult windowResult = windowDp.select(occurrences, false);

                    if (Math.abs(windowResult.totalUtility() - exact) > 1e-9) {
                        windowDisagreements++;
                    }
                    if (!certificateIsValid(windowResult, occurrences)) {
                        certificateFailures++;
                    }

                    double endpoint = endpointDp.select(occurrences, false).totalUtility();
                    double g = greedy.select(occurrences, false).totalUtility();
                    if (endpoint < exact - 1e-9) {
                        endpointBelow++;
                    } else if (endpoint > exact + 1e-9) {
                        endpointAbove++;
                    }
                    if (g < exact - 1e-9) {
                        greedyBelow++;
                    } else if (g > exact + 1e-9) {
                        greedyAbove++;
                    }
                    if (exact > 0) {
                        scored++;
                        endpointRatioSum += endpoint / exact;
                        greedyRatioSum += g / exact;
                    }

                    // Export a sample for the independent ILP reference.
                    if (instances % 40 == 0) {
                        ilp.write(asJson(setting.name(), occurrences, exact));
                        ilp.write('\n');
                        ilpExported++;
                    }
                }

                System.out.printf("%-14s %9d %9s %11s %11s %11s %13.1f%n",
                        setting.name(), instances,
                        windowDisagreements == 0 ? "match" : (windowDisagreements + " MISMATCHES"),
                        "short " + endpointBelow, "short " + greedyBelow,
                        certificateFailures == 0 ? "valid" : (certificateFailures + " FAILED"),
                        (double) totalOccurrences / Math.max(1, instances));

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("setting", setting.name());
                configuration.put("pattern_length", setting.patternLength());
                configuration.put("alphabet", setting.alphabet());
                configuration.put("gap_min", setting.constraints().gapMin());
                configuration.put("gap_max", setting.constraints().gapMax());
                configuration.put("span_min", setting.constraints().spanMin());
                configuration.put("span_max", setting.constraints().spanMax());
                configuration.put("sequence_length_min", setting.minLength());
                configuration.put("sequence_length_max", setting.maxLength());
                configuration.put("quantity_min", QUANTITY_MIN);
                configuration.put("quantity_max", QUANTITY_MAX);
                configuration.put("external_utility", EXTERNAL_UTILITY);
                configuration.put("oracle_limit", oracleLimit);

                Map<String, Object> measured = new LinkedHashMap<>();
                measured.put("instances", instances);
                measured.put("occurrences_per_instance", (double) totalOccurrences / Math.max(1, instances));
                measured.put("window_dp_disagreements", windowDisagreements);
                measured.put("window_dp_certificate_failures", certificateFailures);
                // An exact solver must never come out above the oracle either;
                // recorded separately because "too high" and "too low" are
                // different bugs and collapsing them hides which one happened.
                measured.put("endpoint_dp_below_optimum", endpointBelow);
                measured.put("endpoint_dp_above_optimum", endpointAbove);
                measured.put("greedy_below_optimum", greedyBelow);
                measured.put("greedy_above_optimum", greedyAbove);
                measured.put("endpoint_dp_mean_ratio", scored == 0 ? 1.0 : endpointRatioSum / scored);
                measured.put("greedy_mean_ratio", scored == 0 ? 1.0 : greedyRatioSum / scored);

                out.writeRow(configuration, Map.of("workload", "synthetic-random"),
                        measured, Map.of("machine_invariant", true));
            }

        }

        // Two verifications that had lived only in the test suite. Their counts
        // were quoted in tables — 42.182 matching instances, 30.689 bound pairs —
        // while no run directory contained them, so verify_numbers reported both
        // as untraceable. A number cited in a results table has to come from a
        // result; producing the artifact is the fix, not deleting the number.
        try (ResultWriter verification =
                     new ResultWriter(runDir.resolve("verification.csv"), metadata)) {
            writeMatchingExactness(verification, oracleLimit, seed);
            writeBoundSafety(verification, seed);
        }

        // Separate file: the worked examples carry different columns, and
        // ResultWriter refuses a schema change mid-file precisely so a mixed
        // table cannot form by accident.
        try (ResultWriter examples =
                     new ResultWriter(runDir.resolve("worked_examples.csv"), metadata)) {
            writeWorkedExamples(examples);
        }

        System.out.println();
        System.out.println("ilp_instances=" + RunMetadata.portable(ilpInstances) + "  (" + ilpExported + " instances)");
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    /**
     * S2 and the retracted S3, asserted as rows.
     *
     * <p>S2 is the example the paper opens with, so it has to be executed rather
     * than quoted. S3 was retracted on an additivity argument; a claim that a
     * configuration cannot exist earns a measured row more than a footnote.
     */
    private static void writeWorkedExamples(ResultWriter out) {
        Constraints constraints = new Constraints(0, 1, 2, 3);
        // S2: A B B with q = (1, 1, 9), u = 1. Pattern AB.
        List<Occurrence> s2 = enumerate(new int[]{1, 2, 2}, new double[]{1, 1, 9},
                constraints, new Pattern(1, 2));
        double s2Exact = new WmnosWindowDP(constraints).select(s2, false).totalUtility();
        double s2Greedy = new GreedyEarliestFinish().select(s2, false).totalUtility();

        // One schema for both rows: a claim, what the design says, what the code
        // produces, and whether they agree. Two different shapes here would trip
        // the writer's schema check, and rightly — a table mixing two kinds of
        // row is the thing that check exists to prevent.
        writeClaim(out, "worked-example-S2",
                "A B B, q=(1,1,9), pattern AB, gap[0,1] span[2,3]",
                "exact 10, greedy 2: max cardinality cannot separate the two choices",
                s2.size(), 10.0, s2Exact, 2.0, s2Greedy);

        // S3 retracted: on ABAB, additivity forbids one long occurrence beating
        // two short disjoint ones, so greedy must be optimal for every quantity.
        Constraints wide = new Constraints(0, 2, 2, 4);
        Random random = new Random(31L);
        int trials = 2000;
        long greedyBelow = 0;
        for (int t = 0; t < trials; t++) {
            double[] q = new double[4];
            for (int i = 0; i < 4; i++) {
                q[i] = 1 + random.nextInt(9);
            }
            List<Occurrence> occ = enumerate(new int[]{1, 2, 1, 2}, q, wide, new Pattern(1, 2));
            double exact = new ExhaustiveSelector(24).select(occ, false).totalUtility();
            double g = new GreedyEarliestFinish().select(occ, false).totalUtility();
            if (g < exact - 1e-9) {
                greedyBelow++;
            }
        }
        writeClaim(out, "retracted-example-S3",
                "A B A B, " + trials + " random quantity assignments, pattern AB, gap[0,2] span[2,4]",
                "greedy is optimal for EVERY quantity (additive), so the earlier S3 case does not exist",
                trials, 0.0, (double) greedyBelow, 0.0, (double) greedyBelow);

        System.out.printf("%nS2  occurrences=%d  exact=%.1f  greedy=%.1f  matches design: %s%n",
                s2.size(), s2Exact, s2Greedy,
                Math.abs(s2Exact - 10.0) < 1e-9 && Math.abs(s2Greedy - 2.0) < 1e-9);
        System.out.printf("S3  %d random quantity draws, greedy below optimum %d times -> retraction stands: %s%n",
                trials, greedyBelow, greedyBelow == 0);
    }

    /**
     * The matching fast path on data: for length-two patterns the matching fast path must
     * agree with both the exhaustive oracle and the window dynamic program.
     */
    private static void writeMatchingExactness(ResultWriter out, int oracleLimit, long seed) {
        List<Constraints> settings = List.of(
                new Constraints(0, 2, 2, 8), new Constraints(0, 1, 2, 3),
                new Constraints(0, 4, 2, 10), new Constraints(0, 0, 2, 2),
                new Constraints(0, 3, 2, 6), new Constraints(0, 5, 2, 12));
        long instances = 0;
        long delegated = 0;
        long disagreements = 0;
        for (Constraints constraints : settings) {
            Random random = new Random(seed + constraints.gapMax() * 31L + constraints.spanMax());
            ExhaustiveSelector oracle = new ExhaustiveSelector(oracleLimit + 4);
            WmnosWindowDP window = new WmnosWindowDP(constraints);
            MaxWeightMatchingM2 matching = new MaxWeightMatchingM2(new WmnosWindowDP(constraints));
            for (int trial = 0; trial < 8000; trial++) {
                int length = 6 + random.nextInt(9);
                int[] items = new int[length];
                double[] quantities = new double[length];
                for (int i = 0; i < length; i++) {
                    items[i] = 1 + random.nextInt(2);
                    quantities[i] = 1 + random.nextInt(9);
                }
                int a = 1 + random.nextInt(2);
                int b = 1 + random.nextInt(2);
                List<Occurrence> occurrences =
                        enumerate(items, quantities, constraints, new Pattern(a, b));
                if (occurrences.isEmpty() || occurrences.size() > oracleLimit) {
                    continue;
                }
                instances++;
                if (!MaxWeightMatchingM2.applies(occurrences)) {
                    delegated++;
                }
                double exact = oracle.select(occurrences, false).totalUtility();
                double byWindow = window.select(occurrences, false).totalUtility();
                double byMatching = matching.select(occurrences, false).totalUtility();
                if (Math.abs(exact - byMatching) > 1e-9 || Math.abs(byWindow - byMatching) > 1e-9) {
                    disagreements++;
                }
            }
        }
        writeVerification(out, "matching-exactness-at-length-two", settings.size(),
                "instances", instances, "delegated_to_general_selector", delegated,
                disagreements, 0);
        System.out.printf("%nBound safety  %d instances, %d delegated, %d mismatches%n",
                instances, delegated, disagreements);
    }

    /**
     * The cardinality bound and the bound-safety claim on data: the bound evaluated at P must
     * never fall below the exact average utility of any extension of P.
     */
    private static void writeBoundSafety(ResultWriter out, long seed) {
        record Setting(Constraints constraints, int alphabet, int maxLength, int databases) {
        }
        List<Setting> settings = List.of(
                new Setting(new Constraints(0, 2, 2, 8), 2, 3, 30),
                new Setting(new Constraints(0, 1, 2, 4), 2, 3, 30),
                new Setting(new Constraints(0, 3, 3, 10), 3, 3, 20),
                new Setting(new Constraints(0, 2, 4, 9), 2, 4, 20),
                new Setting(new Constraints(0, 0, 2, 6), 2, 4, 20));
        Random random = new Random(seed);
        long pairs = 0;
        long violationsOne = 0;
        long violationsTwo = 0;
        for (Setting setting : settings) {
            for (int trial = 0; trial < setting.databases(); trial++) {
                Map<Integer, Double> external = new LinkedHashMap<>();
                for (int x = 1; x <= setting.alphabet(); x++) {
                    external.put(x, 1.0 + random.nextInt(9));
                }
                List<QSequence> sequences = new ArrayList<>();
                int sequenceCount = 1 + random.nextInt(3);
                for (int i = 0; i < sequenceCount; i++) {
                    int length = 6 + random.nextInt(6);
                    int[] items = new int[length];
                    double[] quantities = new double[length];
                    for (int k = 0; k < length; k++) {
                        items[k] = 1 + random.nextInt(setting.alphabet());
                        quantities[k] = 1 + random.nextInt(9);
                    }
                    sequences.add(new QSequence(i, items, quantities));
                }
                QDatabase db = new QDatabase("bound", sequences, external);
                PositionDictionary dictionary = PositionDictionary.build(db);
                NoAuubBound1 boundOne = new NoAuubBound1(db);
                NoAuubBound2 boundTwo = new NoAuubBound2(db);

                List<Pattern> patterns = allPatterns(setting.alphabet(), setting.maxLength());
                Map<Pattern, Double> exact = new LinkedHashMap<>();
                Map<Pattern, Double> one = new LinkedHashMap<>();
                Map<Pattern, Double> two = new LinkedHashMap<>();
                for (Pattern p : patterns) {
                    Carrier carrier = carrierOf(db, dictionary,
                            setting.constraints().withoutMinSpan(), p);
                    Carrier occurrences = carrierOf(db, dictionary, setting.constraints(), p);
                    exact.put(p, exactAverageUtility(occurrences, setting.constraints(), p));
                    one.put(p, boundOne.bound(p, carrier));
                    two.put(p, boundTwo.bound(p, carrier));
                }
                for (Pattern p : patterns) {
                    for (Pattern extension : patterns) {
                        if (!isPrefix(p, extension)) {
                            continue;
                        }
                        pairs++;
                        if (exact.get(extension) > one.get(p) + 1e-9) {
                            violationsOne++;
                        }
                        if (exact.get(extension) > two.get(p) + 1e-9) {
                            violationsTwo++;
                        }
                    }
                }
            }
        }
        writeVerification(out, "bound-never-below-attainable", settings.size(),
                "pattern_extension_pairs", pairs, "candidate2_violations", violationsTwo,
                violationsOne, violationsTwo);
        System.out.printf("Bound     %d (pattern, extension) pairs, violations: candidate 1 = %d, candidate 2 = %d%n",
                pairs, violationsOne, violationsTwo);
    }

    /**
     * One schema for every verification row. Two shapes in one file would trip
     * the writer's schema check, and that check is what keeps a mixed table from
     * forming by accident — so the rows are made to share a shape instead.
     */
    private static void writeVerification(ResultWriter out, String check, int settings,
                                          String populationKind, long populationSize,
                                          String secondaryKind, long secondaryValue,
                                          long violations, long secondaryViolations) {
        Map<String, Object> configuration = new LinkedHashMap<>();
        configuration.put("check", check);
        configuration.put("settings", settings);
        configuration.put("population_kind", populationKind);
        configuration.put("secondary_kind", secondaryKind);
        Map<String, Object> measured = new LinkedHashMap<>();
        measured.put("population_size", populationSize);
        measured.put("secondary_value", secondaryValue);
        measured.put("violations", violations);
        measured.put("secondary_violations", secondaryViolations);
        measured.put("holds", violations == 0 && secondaryViolations == 0);
        out.writeRow(configuration, Map.of("workload", "synthetic-random"), measured,
                Map.of("machine_invariant", true));
    }

    private static List<Pattern> allPatterns(int alphabet, int maxLength) {
        List<Pattern> patterns = new ArrayList<>();
        for (int x = 1; x <= alphabet; x++) {
            patterns.add(new Pattern(x));
        }
        for (int length = 1; length < maxLength; length++) {
            List<Pattern> next = new ArrayList<>();
            for (Pattern p : patterns) {
                if (p.length() == length) {
                    for (int x = 1; x <= alphabet; x++) {
                        next.add(p.extend(x));
                    }
                }
            }
            patterns.addAll(next);
        }
        return patterns;
    }

    private static Carrier carrierOf(QDatabase db, PositionDictionary dictionary,
                                     Constraints constraints, Pattern pattern) {
        OccurrenceEnumerator enumerator =
                new OccurrenceEnumerator(dictionary, constraints, true, new Counters());
        Carrier.Builder builder = new Carrier.Builder();
        for (QSequence s : db.sequences()) {
            builder.add(s.sequenceId(), enumerator.enumerate(pattern, s));
        }
        return builder.build();
    }

    private static double exactAverageUtility(Carrier occurrences, Constraints constraints,
                                              Pattern pattern) {
        WmnosWindowDP solver = new WmnosWindowDP(constraints);
        double total = 0;
        for (int i = 0; i < occurrences.size(); i++) {
            total += solver.select(occurrences.occurrences(i), false).totalUtility();
        }
        return total / pattern.length();
    }

    private static boolean isPrefix(Pattern shorter, Pattern longer) {
        if (longer.length() < shorter.length()) {
            return false;
        }
        for (int j = 0; j < shorter.length(); j++) {
            if (shorter.itemAt(j) != longer.itemAt(j)) {
                return false;
            }
        }
        return true;
    }

    /** One row of the claim table: what was claimed, what was measured, do they agree. */
    private static void writeClaim(ResultWriter out, String name, String instance, String claim,
                                   int size, double expectedA, double observedA,
                                   double expectedB, double observedB) {
        Map<String, Object> configuration = new LinkedHashMap<>();
        configuration.put("claim_name", name);
        configuration.put("instance", instance);
        configuration.put("claim", claim);
        Map<String, Object> measured = new LinkedHashMap<>();
        measured.put("size", size);
        measured.put("expected_primary", expectedA);
        measured.put("observed_primary", observedA);
        measured.put("expected_secondary", expectedB);
        measured.put("observed_secondary", observedB);
        measured.put("claim_holds", Math.abs(expectedA - observedA) < 1e-9
                && Math.abs(expectedB - observedB) < 1e-9);
        out.writeRow(configuration, Map.of("workload", "worked-example"), measured,
                Map.of("machine_invariant", true));
    }

    /**
     * The reconstructed set must be pairwise position-disjoint and sum exactly to
     * the reported value. Without this the run would only be checking a number.
     */
    private static boolean certificateIsValid(SelectionResult result, List<Occurrence> occurrences) {
        List<Integer> chosen = result.selectedIndices();
        if (chosen.isEmpty()) {
            return result.selectedCount() == 0 && Math.abs(result.totalUtility()) < 1e-9;
        }
        Set<Integer> used = new HashSet<>();
        double sum = 0;
        for (int index : chosen) {
            Occurrence o = occurrences.get(index);
            for (int p : o.positions()) {
                if (!used.add(p)) {
                    return false;
                }
            }
            sum += o.utility();
        }
        return chosen.size() == result.selectedCount()
                && Math.abs(sum - result.totalUtility()) < 1e-9;
    }

    private static List<Occurrence> randomInstance(Random random, Setting setting, int oracleLimit) {
        int length = setting.minLength()
                + random.nextInt(setting.maxLength() - setting.minLength() + 1);
        int[] items = new int[length];
        double[] quantities = new double[length];
        for (int i = 0; i < length; i++) {
            items[i] = 1 + random.nextInt(setting.alphabet());
            quantities[i] = QUANTITY_MIN + random.nextInt(QUANTITY_MAX - QUANTITY_MIN + 1);
        }
        int[] patternItems = new int[setting.patternLength()];
        for (int j = 0; j < patternItems.length; j++) {
            patternItems[j] = 1 + random.nextInt(setting.alphabet());
        }
        List<Occurrence> occurrences =
                enumerate(items, quantities, setting.constraints(), new Pattern(patternItems));
        if (occurrences.isEmpty() || occurrences.size() > oracleLimit) {
            return null;
        }
        return occurrences;
    }

    private static List<Occurrence> enumerate(int[] items, double[] quantities,
                                              Constraints constraints, Pattern pattern) {
        QSequence sequence = new QSequence(0, items, quantities);
        // Every item of the sequence AND of the pattern needs an entry: a pattern
        // may name an item this particular random sequence happens not to carry,
        // and the enumerator asks for the utility before discovering that.
        Map<Integer, Double> external = new LinkedHashMap<>();
        for (int item : items) {
            external.put(item, EXTERNAL_UTILITY);
        }
        for (int j = 0; j < pattern.length(); j++) {
            external.put(pattern.itemAt(j), EXTERNAL_UTILITY);
        }
        QDatabase db = new QDatabase("sc1", List.of(sequence), external);
        return new OccurrenceEnumerator(PositionDictionary.build(db), constraints, true, new Counters())
                .enumerate(pattern, sequence);
    }

    /** One instance per line, for the independent solver to read. */
    private static String asJson(String setting, List<Occurrence> occurrences, double javaOptimum) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"setting\":\"").append(setting).append("\",\"java_optimum\":")
                .append(javaOptimum).append(",\"positions\":[");
        for (int i = 0; i < occurrences.size(); i++) {
            sb.append(i == 0 ? "[" : ",[");
            int[] positions = occurrences.get(i).positions();
            for (int j = 0; j < positions.length; j++) {
                sb.append(j == 0 ? "" : ",").append(positions[j]);
            }
            sb.append(']');
        }
        sb.append("],\"utilities\":[");
        for (int i = 0; i < occurrences.size(); i++) {
            sb.append(i == 0 ? "" : ",").append(occurrences.get(i).utility());
        }
        sb.append("]}");
        return sb.toString();
    }

    private RunCorrectness() {
    }
}
