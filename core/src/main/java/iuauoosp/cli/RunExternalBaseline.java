// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.baseline.ExternalBaseline;
import iuauoosp.baseline.ExternalProcessRunner;
import iuauoosp.baseline.TkusAdapter;
import iuauoosp.compare.RankingComparison;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.instrument.TimingProtocol;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.QDatabase;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Comparison against an external baseline, under the four timing rules.
 *
 * <h2>Why this runner refuses to print a speed ratio</h2>
 *
 * <p>The project's largest remaining gap is that no performance number has ever
 * been measured against an outside implementation. This runner drives one, and
 * then declines to turn the result into a ratio, because two conditions that a
 * runtime claim needs are not met by any baseline currently vendored:
 *
 * <ul>
 *   <li><b>Same language.</b> HAOP-Miner and MAUE-Miner — the two baselines that
 *       solve <em>this</em> problem — are Python. Timing them against a JVM miner
 *       measures the language gap, not the algorithms. The ratio would be large
 *       and meaningless.</li>
 *   <li><b>Same problem.</b> TKUS is Java, so the language confound disappears —
 *       but it has no non-overlap constraint at all, so it enumerates a different
 *       object. {@code scenarios.yaml} already records this for an earlier scenario: "a runtime
 *       claim against them would compare two different workloads."</li>
 * </ul>
 *
 * <p>Every baseline available therefore fails one of the two. The runner measures
 * both arms anyway, records the timings, and emits {@code ratio_admissible=false}
 * with the reason — because a harness that silently produced the number would be
 * worse than one that produced nothing: the number would be quoted.
 *
 * <h2>What it does measure, and that part is valid</h2>
 *
 * <p>Pattern counts and set agreement are properties of the answers, not of the
 * machine or the language, so they are recorded without caveat. That is the same
 * ground an earlier scenario and an earlier scenario stand on, and it is where the paper's strongest claim
 * already lives.
 *
 * <h2>The one timing rule this design cannot satisfy, stated rather than hidden</h2>
 *
 * <p>Rule 3 requires A/B inside one JVM. An external baseline is a separate
 * process by definition, so cross-process comparison is structural here, not an
 * oversight. The row records {@code same_jvm=false} so no reader can mistake this
 * for a run that met the rule. Rules 1, 2 and 4 — separation verdict, at least
 * five repetitions, one arm per JVM — are enforced.
 */
public final class RunExternalBaseline {

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results"));
        String which = parsed.get("baseline", "tkus");
        int repetitions = Math.max(5, parsed.getInt("repetitions", 5));
        int k = parsed.getInt("k", 20);

        Constraints constraints = new Constraints(
                parsed.getInt("gap-min", 0), parsed.getInt("gap-max", 2),
                parsed.getInt("span-min", 2), parsed.getInt("span-max", 8));

        // Which validity conditions this baseline meets. Both must hold before a
        // ratio may be quoted; neither is a property this runner can fix.
        record Baseline(String name, String language, boolean sameProblem, String why) {
        }
        Baseline meta = switch (which) {
            // A Java port of MAUE-Miner was used during development. It is a derived
            // work of code published without a licence, so it is not distributed;
            // see third_party/maue/NOTICE.md.
            case "maue-java" -> throw new IllegalArgumentException("--baseline maue-java is not "
                    + "available in this distribution: the port derives from code published without a "
                    + "licence (third_party/maue/NOTICE.md)");
            case "tkus" -> new Baseline("TKUS", "java", false,
                    "TKUS has no non-overlap constraint: it enumerates a different object");
            case "maue" -> new Baseline("MAUE-Miner", "python", true,
                    "MAUE-Miner is Python; timing it against a JVM miner measures the language");
            case "haop" -> new Baseline("HAOP-Miner", "python", true,
                    "HAOP-Miner is Python; timing it against a JVM miner measures the language");
            default -> throw new IllegalArgumentException("unknown --baseline " + which
                    + " (tkus | maue | haop)");
        };
        boolean sameLanguage = "java".equals(meta.language());
        boolean ratioAdmissible = sameLanguage && meta.sameProblem();

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);

        RunMetadata metadata = RunMetadata.create("external-baseline", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("baseline", meta.name());
        metadata.put("baseline_language", meta.language());
        metadata.put("same_language", sameLanguage);
        metadata.put("same_problem", meta.sameProblem());
        metadata.put("ratio_admissible", ratioAdmissible);
        metadata.put("ratio_blocked_because", ratioAdmissible ? "" : meta.why());
        metadata.put("same_jvm", false);
        metadata.put("same_jvm_note",
                "structural: an external baseline is a separate process, so timing rule 3 "
                        + "cannot be met by any cross-implementation comparison");
        metadata.put("measurement_class",
                "FEASIBILITY PROBE: timings produced inside a working session");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);
        Path work = Files.createDirectories(runDir.resolve("work"));

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("baseline=%s (%s)  dataset=%s  k=%d  repetitions=%d%n",
                meta.name(), meta.language(), datasetName, k, repetitions);

        MinerConfig config = new MinerConfig();
        config.constraints = constraints;
        config.k = k;
        config.maxPatternLength = parsed.getInt("max-pattern-length", 4);

        TimingProtocol protocol = new TimingProtocol(3, repetitions, false);
        TimingProtocol.Measured<Integer> ours = protocol.measure(
                () -> RankingComparison.mine(db, config).ranking().size(),
                n -> "patterns=" + n);

        // The external arm: timed by the wall clock of the process, repeated the
        // same number of times, warm-up runs discarded exactly as for our arm.
        ExternalBaseline baseline = new TkusAdapter(
                Path.of(parsed.get("baseline-classes", "/tmp/tkus-classes")), datasetName);
        Path input = baseline.prepareInput(db, work);
        ExternalProcessRunner runner =
                new ExternalProcessRunner(work, parsed.getInt("timeout-seconds", 600));
        List<Double> externalMillis = new ArrayList<>();
        ExternalBaseline.Result last = null;
        String failure = null;
        for (int r = 0; r < repetitions + 3; r++) {
            ExternalProcessRunner.Completed done =
                    runner.run(baseline.command(Path.of("java"), input, k));
            if (!done.succeeded()) {
                failure = "exit=" + done.exitCode() + " timedOut=" + done.timedOut()
                        + " stderr=" + done.stderr().strip();
                break;
            }
            if (r >= 3) {
                externalMillis.add((double) done.wallMillis());
            }
            last = baseline.parse(done, work);
        }

        if (failure != null) {
            System.out.println("EXTERNAL BASELINE DID NOT RUN: " + failure);
            System.out.println("This is a result and is recorded as one, not a skipped error.");
        }

        Map<String, Object> configuration = new LinkedHashMap<>();
        configuration.put("dataset", datasetName);
        configuration.put("baseline", meta.name());
        configuration.put("baseline_language", meta.language());
        configuration.put("k", k);
        configuration.put("gap_min", constraints.gapMin());
        configuration.put("gap_max", constraints.gapMax());
        configuration.put("span_min", constraints.spanMin());
        configuration.put("span_max", constraints.spanMax());
        configuration.put("repetitions", repetitions);

        Map<String, Object> measured = new LinkedHashMap<>();
        measured.put("ours_patterns", ours.value());
        measured.put("ours_mean_ms", ours.meanMillis());
        measured.put("ours_sd_ms", ours.sdMillis());
        measured.put("external_ran", failure == null);
        measured.put("external_failure", failure == null ? "" : failure);
        if (!externalMillis.isEmpty()) {
            double[] ext = externalMillis.stream().mapToDouble(Double::doubleValue).toArray();
            TimingProtocol.Measured<Integer> theirs = TimingProtocol.Measured.ofExternalTimings(
                    last == null || last.patternCount() == null ? -1 : last.patternCount().intValue(),
                    ext, 3);
            measured.put("external_patterns", theirs.value());
            measured.put("external_mean_ms", theirs.meanMillis());
            measured.put("external_sd_ms", theirs.sdMillis());
            measured.put("separation_verdict", ours.separationFrom(theirs).toString());
            System.out.printf("  ours    : %8.1f +/- %.1f ms  (%d patterns)%n",
                    ours.meanMillis(), ours.sdMillis(), ours.value());
            System.out.printf("  baseline: %8.1f +/- %.1f ms  (%s patterns)%n",
                    theirs.meanMillis(), theirs.sdMillis(), theirs.value());
            System.out.printf("  separation verdict: %s%n", ours.separationFrom(theirs));
        }
        // Deliberately absent: any speed ratio. The flag and the reason travel in
        // its place so a later reader cannot reconstruct the missing number and
        // assume it was merely forgotten.
        measured.put("ratio_admissible", ratioAdmissible);
        measured.put("ratio_blocked_because", ratioAdmissible ? "" : meta.why());
        measured.put("same_jvm", false);

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            out.writeRow(configuration, Map.of("sequence_count", db.size()), measured,
                    Map.of("machine_invariant", false, "timing_class", "feasibility-probe"));
        }

        System.out.println();
        if (!ratioAdmissible) {
            System.out.println("NO SPEEDUP RATIO REPORTED. Reason: " + meta.why());
            System.out.println("Timing columns are still recorded, but ratio_admissible=false.");
        }
        System.out.println("The same-JVM rule cannot be satisfied: an external baseline is a separate");
        System.out.println("process by definition. This is a structural limitation, recorded as same_jvm=false.");
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    private RunExternalBaseline() {
    }
}
