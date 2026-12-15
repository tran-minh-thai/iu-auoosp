// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.instrument.TimingProtocol;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.MinerConfig;
import iuauoosp.miner.TopKHeap;
import iuauoosp.model.Constraints;
import iuauoosp.model.QDatabase;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Ablation over the flags that must preserve the result set.
 *
 * <h2>What makes this an ablation rather than a comparison</h2>
 *
 * <p>Every arm here differs from the reference in one flag that may only change
 * how long the search takes. The top-k checksum is asserted equal to the
 * reference on every arm, and an arm that fails that assertion stops the run:
 * a flag that changes the answer belongs in an earlier scenario, not in this table. The
 * assertion is the definition of the table, so it is not optional and not a
 * warning.
 *
 * <h2>Why two kinds of column, always both</h2>
 *
 * <p>Each arm reports wall time <em>and</em> the machine-invariant counters. The
 * two disagree, and the disagreement is the finding rather than a nuisance:
 * {@code --incdp} was already measured cutting 38–59% of selector calls while
 * moving wall time by 0.97–1.31x, because the calls it skips are the cheap ones.
 * Printing whichever column flatters the feature and staying quiet about the
 * other is the hardest kind of selective reporting to defend once noticed, so
 * both are always written.
 *
 * <p>When wall time cannot separate two arms, the {@code separation} column says
 * which kind of failure it is: {@code NOT_SEPARATED} means the difference is inside
 * two standard errors, {@code BELOW_RESOLUTION} means it is smaller than this
 * harness can resolve at all. Collapsing the two into one boolean is what let two
 * optimisations be rejected on measurements that could not support any verdict, so
 * a conclusion for such a flag has to rest on the invariant counters, or on a sign
 * test across many configurations — stated as such rather than implied.
 *
 * <h2>Crossovers, not single numbers</h2>
 *
 * <p>Three of these flags are known to lose in part of the parameter space:
 * matching below span 8, pattern join at shallow depth, threshold raising on a
 * small alphabet with a shallow search. One number per flag would be true only
 * of the configuration it came from, so this runner is meant to be swept over
 * configurations and the table built from the sweep.
 */
public final class RunAblation {

    /** One flag, and which direction switching it moves the configuration. */
    private record Arm(String flag, String direction, Consumer<MinerConfig> apply) {
    }

    private static final List<Arm> ARMS = List.of(
            // The bound is a three-way choice, so it gets two arms against the
            // Candidate 2 reference: drop to Candidate 1, and drop it entirely.
            // Expressing this as two booleans produced an arm that measured
            // nothing, because selecting Candidate 2 shadowed the other switch.
            new Arm("bound=none", "off", c -> c.bound = MinerConfig.BoundKind.NONE),
            new Arm("bound=candidate1", "down", c -> c.bound = MinerConfig.BoundKind.CANDIDATE_1),
            new Arm("posdict", "off", c -> c.usePositionDictionary = false),
            new Arm("raise", "off", c -> c.useThresholdRaising = false),
            new Arm("patternjoin", "off", c -> c.usePatternJoin = false),
            new Arm("incdp", "off", c -> c.useIncrementalDp = false),
            // Off in the reference since an earlier scenario measured it losing everywhere, so
            // this arm switches it on, like bound2.
            new Arm("matching2", "on", c -> c.useMatchingFastPath = true),
            new Arm("reachable-extensions", "off", c -> c.restrictExtensionsToReachable = false),
            // A genuine trade, not a free win: sound but weaker, so nodes visited
            // must be read alongside the time.
            new Arm("lemmaA=endpoints", "weaker", c -> c.lemmaAEndpointsOnly = true),
            // Re-measured inside one JVM: the first verdicts on both came from
            // separate JVM invocations, which vary by 22% on the same code.
            new Arm("feasibility-test", "on", c -> c.useGlobalFeasibilityTest = true),
            new Arm("parent-link", "on", c -> c.useParentLinkOccurrences = true),
            // The three optimisations previously judged by before/after across
            // separate JVM runs. Re-armed so they face the same same-JVM test as
            // everything else.
            new Arm("index-intersection", "off", c -> c.useCarrierIndexIntersection = false),
            new Arm("bitset-lemmaA", "off", c -> c.useBitsetLemmaA = false),
            new Arm("primitive-table", "off", c -> c.usePrimitiveCountTable = false));

    private static final List<String> INVARIANTS = List.of(
            "candidates_generated", "selector_calls", "occurrences_enumerated",
            "nodes_visited", "pruned_by_bound", "skipped_exact_evaluation");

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

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);

        MinerConfig reference = new MinerConfig();
        reference.constraints = constraints;
        reference.k = parsed.getInt("k", 20);
        reference.maxPatternLength = parsed.getInt("max-pattern-length", 4);
        reference.matchingFastPathMinSpan = parsed.getInt("matching2-min-span", 8);

        RunMetadata metadata = RunMetadata.create("ablation", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("utility_file", utilityFile.toAbsolutePath().toString());
        metadata.put("warmup_runs", parsed.getInt("warmup", 3));
        metadata.put("alphabet_size", db.characteristics().alphabetSize());
        boolean paired = !parsed.flag("sequential-reference");
        String pairOrder = parsed.get("pair-order", "reference-first");
        if (!pairOrder.equals("reference-first") && !pairOrder.equals("arm-first")) {
            throw new IllegalArgumentException("--pair-order must be reference-first or arm-first, not '" + pairOrder + "'");
        }
        boolean armFirst = pairOrder.equals("arm-first");
        metadata.put("pair_order", pairOrder);
        metadata.put("timing_schedule", paired ? "paired-interleaved-reference" : "single-reference-first");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        TimingProtocol protocol = new TimingProtocol(
                parsed.getInt("warmup", 3), parsed.getInt("repetitions", 0), true);

        // Selecting a subset is sometimes unavoidable: switching off
        // restrict-extensions on a thirty-thousand-symbol alphabet runs the very
        // search that flag exists to prevent, and it does not finish. What must
        // never happen is dropping an arm quietly — a table with a missing row
        // and no note reads as a table where the row was measured and dull.
        List<Arm> selected = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        String requested = parsed.get("arms", "");
        List<String> wanted = requested.isBlank()
                ? List.of()
                : List.of(requested.split(","));
        // When arms are named, they run IN THE ORDER NAMED. The order matters and
        // is not cosmetic: an arm that runs far longer than the rest changes the
        // virtual machine state for everything measured after it, and the
        // reference was measured once, before all of them. Putting the slow arm
        // last leaves nothing behind it to disturb, which is the only way to have
        // one run carry the whole column -- splitting it into two runs gives two
        // references, and here they came out 17% apart, too far to combine.
        //
        // Before this, the order followed the declaration below whatever the
        // operator asked for, so that arrangement could not be expressed.
        if (wanted.isEmpty()) {
            selected.addAll(ARMS);
        } else {
            Map<String, Arm> byFlag = new LinkedHashMap<>();
            for (Arm arm : ARMS) {
                byFlag.put(arm.flag(), arm);
            }
            for (String flag : wanted) {
                Arm arm = byFlag.get(flag.trim());
                if (arm == null) {
                    // Silently dropping it would measure fewer arms than asked for
                    // and say so nowhere; the table would then be short by one with
                    // nothing to show why.
                    throw new IllegalArgumentException(
                            "No such arm: '" + flag.trim() + "'. Known arms: "
                            + String.join(", ", byFlag.keySet()));
                }
                selected.add(arm);
            }
            for (Arm arm : ARMS) {
                if (!wanted.contains(arm.flag())) {
                    skipped.add(arm.flag());
                }
            }
        }
        // --order-seed s shuffles the order of the arms and draws, per arm, which side of the
        // pair takes the first slot. Every process otherwise runs the same deterministic
        // sequence, so whatever that sequence does to the compiled code is the same in every
        // process and repeating processes cannot average it out: two arms identical to the
        // reference read 1.7% to 3.7% away from 1 with an interval across five processes that
        // excluded 1. With a different seed per process, the sequence effect becomes part of
        // the spread across processes, which the interval then covers.
        long orderSeed = Long.parseLong(parsed.get("order-seed", "-1"));
        java.util.Random orderRandom = orderSeed >= 0 ? new java.util.Random(orderSeed) : null;
        if (orderRandom != null) {
            java.util.Collections.shuffle(selected, orderRandom);
        }
        metadata.put("order_seed", orderSeed);
        metadata.put("arms_measured", String.join(",",
                selected.stream().map(Arm::flag).toList()));
        metadata.put("arms_skipped", String.join(",", skipped));

        Counters[] referenceCounters = new Counters[1];
        TimingProtocol.Measured<TopKHeap> referenceMeasured = protocol.measure(
                () -> run(db, reference, referenceCounters), TopKHeap::checksum);
        String referenceChecksum = referenceMeasured.value().checksum();

        // A slow arm changes the JVM state -- compiled code, heap size -- for
        // every arm measured after it, while the reference is measured once,
        // before all of them. Order and elapsed time are what make that visible
        // in the artifact; without them the effect has to be found by comparing
        // separate runs by hand, which is how it was found the first time.
        long armPhaseStartNanos = System.nanoTime();
        int armOrder = 0;

        // A budget expressed as a MULTIPLE of the measured reference, never as an
        // absolute number of seconds: disabling pattern join legitimately costs
        // several hundred times the reference on some databases, so any fixed
        // ceiling either cuts a real measurement or fails to bound a broken one.
        // The multiplier is written into every row, because a ceiling that is not
        // in the artifact cannot be checked by whoever reads the table later.
        double budgetMultiplier = Double.parseDouble(
                parsed.get("arm-budget-multiplier", "1000"));
        double armBudgetMillis = budgetMultiplier > 0
                ? budgetMultiplier * referenceMeasured.meanMillis()
                : 0;

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("%-22s %4s %16s %8s %10s %12s %12s%n",
                "flag", "dir", "wall ms", "ratio", "separation", "candidates", "selectorCalls");
        System.out.printf("%-22s %4s %16s %8s %10s %12s %12s%n",
                "(reference)", "-", referenceMeasured.cell(), "1.00x", "-",
                invariant(referenceCounters[0], "candidates_generated"),
                invariant(referenceCounters[0], "selector_calls"));

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (Arm arm : selected) {
                boolean armFirstHere = orderRandom != null ? orderRandom.nextBoolean() : armFirst;
                armOrder++;
                // Marked before the arm runs, so the column says when this arm
                // STARTED relative to the reference, not how long it took.
                long armStartMillis = (System.nanoTime() - armPhaseStartNanos) / 1_000_000L;
                MinerConfig armConfig = reference.copy();
                arm.apply().accept(armConfig);

                Counters[] armCounters = new Counters[1];
                TimingProtocol.Measured<TopKHeap> measured;
                // Paired by default: the arm is measured interleaved with a fresh measurement
                // of the reference, the order rotating between rounds, and its ratio is taken
                // against that paired reference. Against the single reference measured first
                // in the process, the arm measured first was found 1.7% to 7.7% slower than the
                // same code measured last (certified-ranking scenario); the single reference
                // carried that bias into every ratio of the row. --sequential-reference restores
                // the earlier protocol, only to reproduce old runs.
                TimingProtocol.Measured<TopKHeap> rowReference = referenceMeasured;
                if (paired) {
                    Counters[] pairedReferenceCounters = new Counters[1];
                    java.util.function.Supplier<TopKHeap> referenceAction =
                            () -> run(db, reference, pairedReferenceCounters);
                    java.util.function.Supplier<TopKHeap> armAction =
                            () -> run(db, armConfig, armCounters);
                    // --pair-order arm-first puts the arm in the first slot of the rotation.
                    // It exists to test whether the slot, rather than the configuration,
                    // explains a ratio away from 1 on two identical configurations.
                    List<TimingProtocol.Measured<TopKHeap>> both = armFirstHere
                            ? protocol.measureInterleaved(List.of(armAction, referenceAction),
                                    TopKHeap::checksum, armBudgetMillis, null)
                            : protocol.measureInterleaved(List.of(referenceAction, armAction),
                                    TopKHeap::checksum, armBudgetMillis, null);
                    rowReference = both.get(armFirstHere ? 1 : 0);
                    measured = both.get(armFirstHere ? 0 : 1);
                    if (!referenceChecksum.equals(rowReference.value().checksum())) {
                        throw new IllegalStateException("the paired reference returned a different top-k set");
                    }
                } else {
                    measured = protocol.measure(
                            () -> run(db, armConfig, armCounters), TopKHeap::checksum,
                            armBudgetMillis);
                }

                // The defining assertion of the table. A flag that moves the
                // result is a different method, and no timing comparison between
                // two different methods belongs in an ablation.
                String armChecksum = measured.value().checksum();
                if (!referenceChecksum.equals(armChecksum)) {
                    throw new IllegalStateException(
                            "Flag --" + arm.flag() + " changed the top-k set (" + referenceChecksum
                                    + " versus " + armChecksum + "). It is not a result-preserving "
                                    + "flag, so it belongs in an earlier scenario and this table would be wrong to "
                                    + "carry it.");
                }

                // Ratio is arm over reference: how much the search costs without
                // the feature, so above one means the feature pays.
                double ratio = measured.meanMillis() / rowReference.meanMillis();
                var separation = measured.separationFrom(rowReference);
                boolean separated = separation == iuauoosp.instrument.TimingProtocol.Separation.SEPARATED;

                // Printed as three values, not a boolean: "below resolution" and
                // "not separated" call for different conclusions and reading one as
                // the other is the mistake this column exists to prevent.
                // An abandoned arm is printed and written as OT, never as one of the
                // three separation verdicts: its timing is a lower bound, and reading
                // a lower bound as a measurement is the error the column prevents.
                String verdict = measured.overTime() ? "OT" : switch (separation) {
                    case SEPARATED -> "SEP";
                    case NOT_SEPARATED -> "not-sep";
                    case BELOW_RESOLUTION -> "below-res";
                };
                String separationColumn = measured.overTime() ? "OVER_TIME" : separation.name();
                System.out.printf("%-22s %4s %16s %7.2fx %10s %12s %12s%n",
                        arm.flag(), arm.direction(), measured.cell(), ratio, verdict,
                        invariant(armCounters[0], "candidates_generated"),
                        invariant(armCounters[0], "selector_calls"));

                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("flag", arm.flag());
                configuration.put("direction", arm.direction());
                // Kept next to the string columns on purpose: a row that slips by
                // one position then puts a number under a name that takes text, or
                // text under a name that takes a number, instead of a wrong value
                // that still looks plausible.
                configuration.put("arm_order", armOrder);
                configuration.put("arm_first_slot", paired && armFirstHere);
                configuration.put("arm_elapsed_since_run_start_ms", armStartMillis);
                configuration.put("k", reference.k);
                configuration.put("gap_min", constraints.gapMin());
                configuration.put("gap_max", constraints.gapMax());
                configuration.put("span_min", constraints.spanMin());
                configuration.put("span_max", constraints.spanMax());
                configuration.put("max_pattern_length", reference.maxPatternLength);
                configuration.put("matching2_min_span", reference.matchingFastPathMinSpan);
                configuration.put("alphabet_size", db.characteristics().alphabetSize());
                configuration.put("arm_budget_multiplier", budgetMultiplier);
                configuration.put("arm_budget_ms", armBudgetMillis);

                Map<String, Object> measuredColumns = new LinkedHashMap<>();
                measuredColumns.put("result_preserved", true);
                measuredColumns.put("topk_checksum", armChecksum);
                measuredColumns.put("wall_ratio_arm_over_reference", ratio);
                measuredColumns.put("separation", separationColumn);
                // Kept beside the verdict so a row that slipped one position shows a
                // boolean under a name that takes text, instead of a plausible value.
                measuredColumns.put("arm_over_time", measured.overTime());
                // Both kinds of column, on every row. The invariant counters are
                // the fallback conclusion whenever the timings cannot separate
                // the arms, and they are recorded whether or not that happens.
                Map<String, Object> referenceRow = referenceCounters[0].asRow();
                Map<String, Object> armRow = armCounters[0].asRow();
                for (String key : INVARIANTS) {
                    double referenceValue = ((Number) referenceRow.get(key)).doubleValue();
                    double armValue = ((Number) armRow.get(key)).doubleValue();
                    measuredColumns.put("reference_" + key, referenceValue);
                    measuredColumns.put("arm_" + key, armValue);
                    measuredColumns.put("ratio_" + key,
                            referenceValue == 0 ? Double.NaN : armValue / referenceValue);
                }
                for (String key : List.of("raising_pairs_evaluated",
                        "raising_pairs_skipped_by_bound", "raising_pairs_skipped_by_cap",
                        "threshold_after_raising")) {
                    measuredColumns.put("arm_" + key, armRow.get(key));
                    measuredColumns.put("reference_" + key, referenceRow.get(key));
                }

                Map<String, Object> timings = new LinkedHashMap<>(measured.asRow("arm"));
                timings.putAll(rowReference.asRow("reference"));
                timings.put("reference_paired", paired);

                out.writeRow(configuration, Map.of(
                                "sequence_count", db.size(),
                                "quantity_cv", db.characteristics().quantityCv()),
                        measuredColumns, timings);
            }
        }
        if (!skipped.isEmpty()) {
            System.out.println("SKIPPED (not measured, not to be read as measured-and-dull): "
                    + String.join(", ", skipped));
        }
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    /**
     * One mining run, publishing its counters through the holder so the caller
     * keeps the counters of the last measured repetition. Counters are invariant
     * across repetitions of one configuration, which the protocol's checksum
     * check already forces, so any repetition's counters describe them all.
     */
    private static TopKHeap run(QDatabase db, MinerConfig config, Counters[] holder) {
        Counters counters = new Counters();
        TopKHeap heap = new IuooMiner(db, config.copy(), counters, new PhaseTimer()).mine();
        holder[0] = counters;
        return heap;
    }

    private static String invariant(Counters counters, String key) {
        return String.valueOf(((Number) counters.asRow().get(key)).longValue());
    }
}
