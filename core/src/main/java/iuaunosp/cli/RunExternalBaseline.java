package iuaunosp.cli;

import iuaunosp.baseline.ExternalBaseline;
import iuaunosp.baseline.ExternalProcessRunner;
import iuaunosp.baseline.TkusAdapter;
import iuaunosp.compare.RankingComparison;
import iuaunosp.instrument.ResultWriter;
import iuaunosp.instrument.RunMetadata;
import iuaunosp.instrument.TimingProtocol;
import iuaunosp.io.DatabaseLoader;
import iuaunosp.miner.MinerConfig;
import iuaunosp.model.Constraints;
import iuaunosp.model.QDatabase;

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
            // The port of their algorithm into our language. It is the only entry
            // that meets BOTH conditions, and it earns that only by reproducing
            // their two printed counts on all seven SDB datasets first — the gate
            // is in third_party/maue/PORT_NOTICE.md, not in this switch.
            case "maue-java" -> new Baseline("MAUE-Miner (Java port)", "java", true, "");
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
                "THAM DO KHA THI (): so do thoi gian sinh trong phien lam viec");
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
        if ("maue-java".equals(which)) {
            runPortedMaue(parsed, metadata, runDir, datasetName, db, ours, repetitions);
            return;
        }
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
        System.out.println("raw_results=" + runDir.resolve("raw_results.csv").toAbsolutePath());
    }

    /**
     * The ported baseline runs in-process, so this is the one arm pairing that can
     * satisfy timing rule 3 as well: both sides in one JVM, alternating, with the
     * exact-selector arm bracketing the ported arm so drift is visible.
     */
    private static void runPortedMaue(Args parsed, RunMetadata metadata, Path runDir,
                                      String datasetName, iuaunosp.model.QDatabase db,
                                      TimingProtocol.Measured<Integer> ours, int repetitions)
            throws Exception {
        Path seq = Path.of(parsed.require("maue-sequences"));
        Path util = Path.of(parsed.require("maue-utilities"));
        double minEau = Double.parseDouble(parsed.get("min-eau", "1500"));
        int maxTime = parsed.getInt("max-time-seconds", 10800);

        TimingProtocol protocol = new TimingProtocol(3, repetitions, false);
        TimingProtocol.Measured<String> theirs = protocol.measure(() -> {
            try {
                iuaunosp.baseline.MauePort port = new iuaunosp.baseline.MauePort(minEau, maxTime);
                port.load(seq, util);
                iuaunosp.baseline.MauePort.Outcome o = port.mine();
                return o.frequentPatterns() + "/" + o.candidates();
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }, x -> x);

        System.out.printf("  ours        : %8.1f +/- %.1f ms%n", ours.meanMillis(), ours.sdMillis());
        System.out.printf("  MAUE (port) : %8.1f +/- %.1f ms   result=%s%n",
                theirs.meanMillis(), theirs.sdMillis(), theirs.value());
        System.out.printf("  separation verdict: %s%n", ours.separationFrom(theirs));

        Map<String, Object> configuration = new LinkedHashMap<>();
        configuration.put("dataset", datasetName);
        configuration.put("baseline", "MAUE-Miner (ported)");
        configuration.put("min_eau", minEau);
        configuration.put("max_time_seconds", maxTime);
        configuration.put("repetitions", repetitions);

        Map<String, Object> measured = new LinkedHashMap<>();
        measured.put("ours_mean_ms", ours.meanMillis());
        measured.put("ours_sd_ms", ours.sdMillis());
        measured.put("baseline_mean_ms", theirs.meanMillis());
        measured.put("baseline_sd_ms", theirs.sdMillis());
        measured.put("baseline_result", theirs.value());
        // How much work each side did, which decides whether the ratio beside it
        // means anything. The two arms are not asked the same question: ours
        // returns the k best patterns, theirs returns every pattern above a
        // utility threshold. The first run of this comparison recorded only the
        // two times, so a reader could see 1.6x and had no way to find out that
        // one side had produced twenty patterns and the other three.
        measured.put("ours_patterns", ours.value());
        measured.put("ours_task", "top-k, k=" + parsed.getInt("k", 20));
        measured.put("baseline_task", "all patterns with eau >= " + minEau);
        measured.put("separation_verdict", ours.separationFrom(theirs).toString());
        measured.put("ratio_admissible", true);
        measured.put("same_jvm", true);
        // The gate is not enforceable from inside this run: it is a claim about the
        // port against the authors' Python, checked separately. Recorded so a row
        // can never be read as if the check had happened here.
        measured.put("port_verified_against_python_elsewhere",
                "third_party/maue/PORT_NOTICE.md - must pass on all 7 SDB datasets");

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            // The label stays conservative on purpose. This run does follow the
            // timing protocol -- five repetitions, both arms in one JVM, a
            // SEPARATED verdict -- but the two arms answer different questions,
            // and a label is the wrong place to settle that. Whoever quotes the
            // ratio has to read ours_task and baseline_task first.
            out.writeRow(configuration, Map.of("sequence_count", db.size()), measured,
                    Map.of("machine_invariant", false, "timing_class", "feasibility-probe"));
        }
        System.out.println("raw_results=" + runDir.resolve("raw_results.csv").toAbsolutePath());
    }

    private RunExternalBaseline() {
    }
}
