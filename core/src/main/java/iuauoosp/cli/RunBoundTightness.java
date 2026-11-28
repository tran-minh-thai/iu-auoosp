// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.bound.CardinalityBound;
import iuauoosp.bound.NoAuubBound1;
import iuauoosp.bound.NoAuubBound2;
import iuauoosp.bound.RemainingUtilityBound;
import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.QDatabase;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How tight are the upper bounds, and how much do they prune.
 *
 * <p>Two passes, because the two questions need different populations.
 *
 * <p><b>Tightness</b> runs the search with pruning disabled, so every candidate
 * reaches exact evaluation and every bound can be compared against the value it
 * is bounding. Measuring tightness with pruning on would sample only the
 * candidates the bound failed to remove — precisely the ones where it is
 * loosest — and would flatter or damn a bound depending on how well it works.
 *
 * <p><b>Pruning power</b> then runs the search once per bound and reports the
 * invariant counters. Note that the number of pruning <em>events</em> is not a
 * measure of pruning power: a tighter bound cuts higher in the tree and thereby
 * removes the descendants that would themselves have been cut, so the event
 * count can fall while the work falls further. Candidates generated, selector
 * calls and nodes visited are the honest quantities.
 *
 * <p>Ratios are reported as a distribution, not a mean. A bound that is tight on
 * most candidates and hopeless on a few prunes very differently from one that is
 * uniformly mediocre, and the mean cannot tell them apart.
 */
public final class RunBoundTightness {

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results"));

        Constraints constraints = new Constraints(
                parsed.getInt("gap-min", 0),
                parsed.getInt("gap-max", 2),
                parsed.getInt("span-min", 2),
                parsed.getInt("span-max", 8));
        int maxPatternLength = parsed.getInt("max-pattern-length", 3);
        int k = parsed.getInt("k", 20);

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);

        NoAuubBound1 candidateOne = new NoAuubBound1(db);
        NoAuubBound1 lemmaBOnly = new NoAuubBound1(db, EnumSet.noneOf(CardinalityBound.Refinement.class));
        NoAuubBound2 candidateTwo = new NoAuubBound2(db);
        RemainingUtilityBound control = new RemainingUtilityBound();

        List<Double> ratioOne = new ArrayList<>();
        List<Double> ratioTwo = new ArrayList<>();
        List<Double> ratioLemmaB = new ArrayList<>();
        List<Double> ratioControl = new ArrayList<>();
        long[] violations = new long[4];
        long[] evaluated = {0};

        MinerConfig tightness = new MinerConfig();
        tightness.constraints = constraints;
        tightness.k = k;
        tightness.maxPatternLength = maxPatternLength;
        // Pruning off, so the measured population is every candidate rather than
        // the ones the bound could not remove.
        tightness.bound = MinerConfig.BoundKind.NONE;
        tightness.useThresholdRaising = false;
        tightness.useIncrementalDp = false;
        tightness.candidateObserver = (pattern, carrier, cardinalities, exact) -> {
            evaluated[0]++;
            if (exact <= 0) {
                return;
            }
            double one = candidateOne.bound(pattern, carrier);
            double two = candidateTwo.bound(pattern, carrier);
            double lemma = lemmaBOnly.bound(pattern, carrier);
            double ctrl = control.bound(pattern, carrier);
            ratioOne.add(one / exact);
            ratioTwo.add(two / exact);
            ratioLemmaB.add(lemma / exact);
            ratioControl.add(ctrl / exact);
            if (one + 1e-9 < exact) violations[0]++;
            if (two + 1e-9 < exact) violations[1]++;
            if (lemma + 1e-9 < exact) violations[2]++;
            if (ctrl + 1e-9 < exact) violations[3]++;
        };
        new IuooMiner(db, tightness, new Counters(), new PhaseTimer()).mine();

        RunMetadata metadata = RunMetadata.create("bound-tightness", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("candidates_measured", ratioOne.size());
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("candidates evaluated=%d, scored=%d%n", evaluated[0], ratioOne.size());
        System.out.printf("%-26s %9s %9s %9s %9s %11s %12s%n",
                "bound", "p10", "median", "p90", "max", "selfViol", "subtreeSafe");
        report("no-auub-1", ratioOne, violations[0], true);
        report("no-auub-1 (Lemma B only)", ratioLemmaB, violations[2], true);
        report("no-auub-2", ratioTwo, violations[1], true);
        report("remaining-utility control", ratioControl, violations[3], false);
        System.out.println();
        System.out.println("The control is tighter on the pattern it is evaluated on and is NOT");
        System.out.println("safe for extensions, so it cannot prune a subtree. Ranking these four");
        System.out.println("by tightness alone would recommend the one that loses top-k patterns.");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            String[] names = {"no-auub-1", "no-auub-1-lemmaB", "no-auub-2", "remaining-utility-control"};
            List<List<Double>> all = List.of(ratioOne, ratioLemmaB, ratioTwo, ratioControl);
            long[] viol = {violations[0], violations[2], violations[1], violations[3]};
            for (int i = 0; i < names.length; i++) {
                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("bound", names[i]);
                configuration.put("gap_min", constraints.gapMin());
                configuration.put("gap_max", constraints.gapMax());
                configuration.put("span_min", constraints.spanMin());
                configuration.put("span_max", constraints.spanMax());
                configuration.put("max_pattern_length", maxPatternLength);

                Map<String, Object> measured = new LinkedHashMap<>();
                measured.put("candidates_scored", all.get(i).size());
                measured.put("over_ratio_p10", percentile(all.get(i), 0.10));
                measured.put("over_ratio_median", percentile(all.get(i), 0.50));
                measured.put("over_ratio_p90", percentile(all.get(i), 0.90));
                measured.put("over_ratio_max", all.get(i).stream()
                        .mapToDouble(Double::doubleValue).max().orElse(0));
                measured.put("self_safety_violations", viol[i]);
                measured.put("subtree_safe", !names[i].equals("remaining-utility-control"));

                // Pruning power for this bound, from its own run.
                if (names[i].equals("remaining-utility-control")) {
                    // Cannot prune with a bound that is not subtree-safe, so there
                    // is no pruning row for it. Leaving the columns blank is the
                    // honest presentation; filling them from a run that used a
                    // different bound would be worse than useless.
                    measured.put("candidates_generated", "");
                    measured.put("selector_calls", "");
                    measured.put("nodes_visited", "");
                    measured.put("pruning_events", "");
                    out.writeRow(configuration, Map.of(
                            "sequence_count", db.size(),
                            "alphabet_size", db.characteristics().alphabetSize()),
                            measured,
                            // Every column here is a count or a ratio of counts;
                            // the file carries no duration at all. Saying so lets
                            // the scenario run anywhere instead of queueing behind
                            // the measurement machine, and stops the coverage tool
                            // treating it as machine-dependent by default.
                            Map.of("machine_invariant", true));
                    continue;
                }
                Counters counters = new Counters();
                MinerConfig pruning = new MinerConfig();
                pruning.constraints = constraints;
                pruning.k = k;
                pruning.maxPatternLength = maxPatternLength;
                // Named explicitly rather than through the flags: the flags cannot
                // express "Candidate 1 with Lemma A switched off", and a run that
                // silently used the full bound would mislabel the row.
                pruning.boundOverride = switch (names[i]) {
                    case "no-auub-1" -> candidateOne;
                    case "no-auub-1-lemmaB" -> lemmaBOnly;
                    case "no-auub-2" -> candidateTwo;
                    default -> throw new IllegalStateException("no pruning arm for " + names[i]);
                };
                new IuooMiner(db, pruning, counters, new PhaseTimer()).mine();
                Map<String, Object> row = counters.asRow();
                measured.put("candidates_generated", row.get("candidates_generated"));
                measured.put("selector_calls", row.get("selector_calls"));
                measured.put("nodes_visited", row.get("nodes_visited"));
                measured.put("pruning_events", row.get("pruned_by_bound"));

                out.writeRow(configuration, Map.of(
                        "sequence_count", db.size(),
                        "alphabet_size", db.characteristics().alphabetSize()),
                        measured, Map.of("machine_invariant", true));
            }
        }
    }

    private static void report(String name, List<Double> ratios, long violations,
                               boolean subtreeSafe) {
        System.out.printf("%-26s %9.3f %9.3f %9.3f %9.3f %11d %12s%n", name,
                percentile(ratios, 0.10), percentile(ratios, 0.50),
                percentile(ratios, 0.90),
                ratios.stream().mapToDouble(Double::doubleValue).max().orElse(0),
                violations, subtreeSafe ? "yes" : "NO");
    }

    private static double percentile(List<Double> values, double q) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Double::compareTo);
        int index = (int) Math.min(sorted.size() - 1L, Math.round(q * (sorted.size() - 1)));
        return sorted.get(index);
    }

    private RunBoundTightness() {
    }
}
