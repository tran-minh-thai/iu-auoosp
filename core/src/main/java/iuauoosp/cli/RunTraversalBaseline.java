// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.instrument.Counters;
import iuauoosp.instrument.MemoryMeter;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.instrument.TimingProtocol;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.MinerConfig;
import iuauoosp.miner.TopKHeap;
import iuauoosp.model.Constraints;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Running time and peak memory of the queue-traversal baseline against the exact
 * selector, along k, the span upper bound and database size.
 *
 * <h2>Two arms, one miner</h2>
 *
 * <p>Both arms are this miner with one enum value changed: the exact sliding-window
 * program ({@code WINDOW_DP}) and the left-to-right queue traversal of HAOP-Miner's
 * support routine extended with gap and span admission ({@code QUEUE_TRAVERSAL}).
 * Search, bounds, index structures and data are shared, so a difference in time or
 * memory is a difference of the selection rule and of what that rule does to the
 * search — a lower traversal value lowers the top-k threshold and prunes less.
 * The counters in every row are what separates those two causes.
 *
 * <h2>One axis at a time</h2>
 *
 * <p>Each point moves one parameter away from a reference point (k = 20, span
 * upper bound 8, the whole database); the reference is measured once and belongs
 * to all three axes, which the {@code axes} column lists. Database subsets are
 * order-preserving prefixes of the sequence list, never samples: the measure is
 * defined on position order, and a sample would change the object measured.
 *
 * <p>A fourth axis, {@code positions}, keeps every sequence but only the first
 * fraction of its positions. It exists because the size axis cannot act on a
 * database of one sequence — a genome, say — where every prefix of the sequence
 * list is the whole database; five of the eleven databases of the paper are of
 * that kind (measured 2026-09-26: the size axis gave the same database at all five
 * points). The number of distinct size points actually obtained is written into
 * the metadata, so a reader can tell a degenerate size axis from a flat one.
 *
 * <h2>Timing and memory are measured apart</h2>
 *
 * <p>Timing follows {@link TimingProtocol} unchanged. Memory is read in one further
 * call per arm and point, by {@link MemoryMeter}, whose sampling thread would
 * otherwise sit inside the timed repetitions. It is an interval that contains the
 * true peak, not a single number.
 *
 * <h2>Where the output may carry a time</h2>
 *
 * <p>Only in a tree whose {@code .artifact-tree} declares {@code role: measurement},
 * or in an unmarked directory when the session has declared the measurement machine
 * ({@code IUOO_DEDICATED_MACHINE=1}, which {@code run_all_experiments.sh} demands) —
 * the session directories on that machine carry no marker and are copied into the
 * measurement tree on publication, where {@code push_results.sh} checks the machine.
 * Inside a probe or invariant tree it never records a time, declaration or not. In
 * every other case each arm runs once and the row carries the answer and the
 * counters only: a column that is absent cannot be quoted by mistake. A point that exceeds
 * its budget or runs out of memory is written with that status rather than left
 * out, so an unfinished cell cannot pass for one nobody asked for.
 */
public final class RunTraversalBaseline {

    private record Arm(String name, MinerConfig.SelectorKind selector) {
    }

    private static final List<Arm> ARMS = List.of(
            new Arm("exact-window-dp", MinerConfig.SelectorKind.WINDOW_DP),
            new Arm("queue-traversal", MinerConfig.SelectorKind.QUEUE_TRAVERSAL));

    /** One point of the design: a configuration and the axes it lies on. */
    private record Point(int k, int spanMax, double sizeFraction, double positionsFraction,
                         Set<String> axes) {
    }

    /** Outcome of one arm at one point. */
    private record Outcome(String status, TopKHeap heap, Counters counters,
                           TimingProtocol.Measured<TopKHeap> timing, MemoryMeter.Reading memory) {
    }

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results-probe"));

        int gapMin = parsed.getInt("gap-min", 0);
        int gapMax = parsed.getInt("gap-max", 2);
        int spanMin = parsed.getInt("span-min", 2);
        int referenceSpanMax = parsed.getInt("span-max", 8);
        int referenceK = parsed.getInt("k", 20);
        int maxPatternLength = parsed.getInt("max-pattern-length", 4);
        List<Integer> ks = integers(parsed.get("k-values", "10,20,50,100"));
        List<Integer> spans = integers(parsed.get("span-max-values", "4,6,8,10"));
        List<Double> fractions = decimals(parsed.get("size-fractions", "0.2,0.4,0.6,0.8,1.0"));
        List<Double> positionFractions =
                decimals(parsed.get("positions-fractions", "0.2,0.4,0.6,0.8,1.0"));
        Set<String> axes = new LinkedHashSet<>(List.of(parsed.get("axes", "k,span-max,size").split(",")));
        double budgetMillis = parsed.getInt("cell-budget-minutes", 60) * 60_000.0;
        long sampleMicros = parsed.getInt("memory-sample-us", 1000);
        // --arms keeps a subset of the arms, in their fixed order. The exact selector must stay:
        // every row compares its answer with the exact arm's.
        List<String> wanted = List.of(parsed.get("arms", "exact-window-dp,queue-traversal").split(","));
        List<Arm> arms = new ArrayList<>();
        for (Arm arm : ARMS) {
            if (wanted.contains(arm.name())) {
                arms.add(arm);
            }
        }
        for (String name : wanted) {
            if (ARMS.stream().noneMatch(a -> a.name().equals(name))) {
                throw new IllegalArgumentException("unknown arm '" + name + "'; use exact-window-dp, queue-traversal");
            }
        }
        if (arms.stream().noneMatch(a -> a.name().equals("exact-window-dp"))) {
            throw new IllegalArgumentException("--arms must include exact-window-dp, the reference of every row");
        }

        String role = treeRole(outputDir);
        boolean declared = "1".equals(System.getenv("IUOO_DEDICATED_MACHINE"));
        boolean measuring = recordsTiming(role, declared);
        String why = "measurement".equals(role) ? "output tree declares role: measurement"
                : measuring ? "unmarked session directory on a declared measurement machine"
                : "unmarked".equals(role) ? "unmarked directory and no measurement machine declared"
                : "output tree declares role: " + role;

        QDatabase full = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);
        for (int i = 0; i < full.size(); i++) {
            if (full.sequences().get(i).sequenceId() != i) {
                throw new IllegalStateException("Sequence " + i + " carries id "
                        + full.sequences().get(i).sequenceId() + ". The miner looks sequences up "
                        + "by id, so a prefix of the list would then address the wrong ones.");
            }
        }
        List<Point> points = design(axes, ks, spans, fractions, positionFractions,
                referenceK, referenceSpanMax);
        long distinctSizes = fractions.stream().map(f -> sequencesKept(full.size(), f)).distinct().count();

        RunMetadata metadata = RunMetadata.create("traversal-baseline", parsed.get("label", ""));
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("utility_file", utilityFile.toAbsolutePath().toString());
        metadata.put("arms", String.join(", ", arms.stream().map(Arm::name).toList()));
        metadata.put("output_tree_role", role);
        metadata.put("timing_and_memory_recorded", measuring);
        metadata.put("timing_and_memory_reason", why);
        metadata.put("reference_point", "k=" + referenceK + " span=[" + spanMin + "," + referenceSpanMax
                + "] gap=[" + gapMin + "," + gapMax + "] max_pattern_length=" + maxPatternLength
                + " size_fraction=1.0 positions_fraction=1.0");
        metadata.put("axes", String.join(",", axes));
        metadata.put("points", points.size());
        metadata.put("size_axis_distinct_databases", distinctSizes);
        metadata.put("size_axis_fractions", fractions.size());
        metadata.put("cell_budget_minutes", budgetMillis / 60_000.0);
        metadata.put("memory_sample_interval_us", sampleMicros);
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        System.out.println("output: " + why + (measuring
                ? " -- timing and memory are recorded"
                : " -- each arm runs once and no time or memory column is written"));
        System.out.printf("%-6s %5s %5s %6s %6s  %-16s %-10s %10s %12s %14s %14s%n", "axes", "k", "span",
                "size", "pos", "arm", "status", "patterns", "nodes", "mean ms", "peak MB<=");

        TimingProtocol protocol = new TimingProtocol(
                parsed.getInt("warmup", 3), parsed.getInt("repetitions", 0), true);
        MemoryMeter meter = new MemoryMeter(sampleMicros);

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (Point point : points) {
                QDatabase db = truncate(prefix(full, point.sizeFraction()), point.positionsFraction());
                Constraints constraints = new Constraints(gapMin, gapMax, spanMin, point.spanMax());
                Map<String, Outcome> outcomes = new LinkedHashMap<>();
                for (Arm arm : arms) {
                    MinerConfig config = new MinerConfig();
                    config.constraints = constraints;
                    config.k = point.k();
                    config.maxPatternLength = maxPatternLength;
                    config.selector = arm.selector();
                    outcomes.put(arm.name(), measuring
                            ? measure(db, config, protocol, meter, budgetMillis)
                            : once(db, config));
                }
                Outcome exact = outcomes.get("exact-window-dp");
                for (Arm arm : arms) {
                    Outcome o = outcomes.get(arm.name());
                    out.writeRow(configurationRow(point, constraints, maxPatternLength, arm),
                            datasetRow(datasetName, db, point),
                            answerRow(o, exact),
                            measuring ? measuredRow(o, exact) : Map.of());
                    print(point, arm, o, db);
                }
            }
        }
        System.out.println();
        System.out.println(measuring
                ? "Times and memory are measurements of this machine; counters are machine-invariant."
                : "Counters only. Re-run into the measurement tree for times and memory.");
        System.out.println("raw_results=" + RunMetadata.portable(runDir.resolve("raw_results.csv")));
    }

    // ---------------------------------------------------------------- design

    /**
     * The points of the design, each once, with the axes it lies on. Public for the
     * test that checks the reference point is shared rather than measured twice.
     */
    public static List<String> designKeys(Set<String> axes, List<Integer> ks, List<Integer> spans,
                                          List<Double> sizes, List<Double> positions,
                                          int referenceK, int referenceSpan) {
        List<String> out = new ArrayList<>();
        for (Point p : design(axes, ks, spans, sizes, positions, referenceK, referenceSpan)) {
            out.add(p.k() + "/" + p.spanMax() + "/" + p.sizeFraction() + "/" + p.positionsFraction()
                    + " " + String.join(";", p.axes()));
        }
        return out;
    }

    private static List<Point> design(Set<String> axes, List<Integer> ks, List<Integer> spans,
                                      List<Double> fractions, List<Double> positionFractions,
                                      int referenceK, int referenceSpan) {
        for (String axis : axes) {
            if (!Set.of("k", "span-max", "size", "positions").contains(axis)) {
                throw new IllegalArgumentException(
                        "unknown axis '" + axis + "'; use k, span-max, size, positions");
            }
        }
        Map<String, Point> byKey = new LinkedHashMap<>();
        java.util.function.BiConsumer<Point, String> add = (p, axis) -> {
            String key = p.k() + "/" + p.spanMax() + "/" + p.sizeFraction() + "/" + p.positionsFraction();
            Point existing = byKey.get(key);
            Set<String> on = new LinkedHashSet<>(existing == null ? Set.of() : existing.axes());
            on.add(axis);
            byKey.put(key, new Point(p.k(), p.spanMax(), p.sizeFraction(), p.positionsFraction(), on));
        };
        if (axes.contains("k")) {
            for (int k : ks) {
                add.accept(new Point(k, referenceSpan, 1.0, 1.0, Set.of()), "k");
            }
        }
        if (axes.contains("span-max")) {
            for (int s : spans) {
                add.accept(new Point(referenceK, s, 1.0, 1.0, Set.of()), "span-max");
            }
        }
        if (axes.contains("size")) {
            for (double f : fractions) {
                requireFraction("size", f);
                add.accept(new Point(referenceK, referenceSpan, f, 1.0, Set.of()), "size");
            }
        }
        if (axes.contains("positions")) {
            for (double f : positionFractions) {
                requireFraction("positions", f);
                add.accept(new Point(referenceK, referenceSpan, 1.0, f, Set.of()), "positions");
            }
        }
        return new ArrayList<>(byKey.values());
    }

    private static void requireFraction(String axis, double f) {
        if (!(f > 0 && f <= 1)) {
            throw new IllegalArgumentException(axis + " fraction must lie in (0, 1], got " + f);
        }
    }

    /** Sequences a size fraction keeps: the same rule {@link #prefix} applies. */
    public static int sequencesKept(int sequences, double fraction) {
        return fraction >= 1.0 ? sequences : Math.max(1, (int) Math.ceil(fraction * sequences));
    }

    /**
     * Every sequence cut to its first {@code ceil(fraction * length)} positions, at
     * least one; identifiers kept, so the miner still finds each sequence at its index.
     * A prefix, never a sample, for the same reason as the size axis.
     */
    public static QDatabase truncate(QDatabase db, double fraction) {
        if (fraction >= 1.0) {
            return db;
        }
        List<QSequence> cut = new ArrayList<>(db.size());
        Map<Integer, Double> external = new LinkedHashMap<>();
        for (QSequence s : db.sequences()) {
            int l = Math.max(1, (int) Math.ceil(fraction * s.length()));
            int[] items = new int[l];
            double[] quantities = new double[l];
            for (int i = 0; i < l; i++) {
                items[i] = s.itemAt(i);
                quantities[i] = s.quantityAt(i);
                external.put(items[i], db.externalUtility(items[i]));
            }
            cut.add(new QSequence(s.sequenceId(), items, quantities));
        }
        return new QDatabase(db.name() + "-p" + fraction, cut, external);
    }

    private static QDatabase prefix(QDatabase db, double fraction) {
        if (fraction >= 1.0) {
            return db;
        }
        int n = sequencesKept(db.size(), fraction);
        Map<Integer, Double> external = new LinkedHashMap<>();
        for (QSequence s : db.sequences()) {
            for (int item : s.itemsView()) {
                external.put(item, db.externalUtility(item));
            }
        }
        return new QDatabase(db.name() + "-n" + n,
                new ArrayList<>(db.sequences().subList(0, n)), external);
    }

    // ---------------------------------------------------------------- running

    private static Outcome once(QDatabase db, MinerConfig config) {
        Counters counters = new Counters();
        try {
            TopKHeap heap = new IuooMiner(db, config.copy(), counters, new PhaseTimer()).mine();
            return new Outcome("ok", heap, counters, null, null);
        } catch (OutOfMemoryError e) {
            return new Outcome("out_of_memory", null, counters, null, null);
        }
    }

    private static Outcome measure(QDatabase db, MinerConfig config, TimingProtocol protocol,
                                   MemoryMeter meter, double budgetMillis) {
        Counters[] last = new Counters[1];
        TimingProtocol.Measured<TopKHeap> timing;
        try {
            timing = protocol.measure(() -> {
                Counters counters = new Counters();
                TopKHeap heap = new IuooMiner(db, config.copy(), counters, new PhaseTimer()).mine();
                last[0] = counters;
                return heap;
            }, TopKHeap::checksum, budgetMillis);
        } catch (OutOfMemoryError e) {
            return new Outcome("out_of_memory", null, last[0], null, null);
        }
        if (timing.overTime()) {
            // A memory call would cost as long again as the call that ran out of
            // budget, so it is not made; the row says so instead of leaving a blank.
            return new Outcome("over_time", timing.value(), last[0], timing, null);
        }
        try {
            MemoryMeter.Measured<TopKHeap> memory = meter.measure(() ->
                    new IuooMiner(db, config.copy(), new Counters(), new PhaseTimer()).mine());
            if (!memory.value().checksum().equals(timing.value().checksum())) {
                throw new IllegalStateException("The memory call returned a different top-k ("
                        + memory.value().checksum() + ") from the timed calls ("
                        + timing.value().checksum() + "); the two readings would describe "
                        + "different computations.");
            }
            return new Outcome("ok", timing.value(), last[0], timing, memory.reading());
        } catch (OutOfMemoryError e) {
            return new Outcome("out_of_memory_in_memory_call", timing.value(), last[0], timing, null);
        }
    }

    // ---------------------------------------------------------------- rows

    private static Map<String, Object> configurationRow(Point p, Constraints c, int maxLength, Arm arm) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("axes", String.join(";", p.axes()));
        row.put("arm", arm.name());
        row.put("selector", arm.selector().name());
        row.put("k", p.k());
        row.put("gap_min", c.gapMin());
        row.put("gap_max", c.gapMax());
        row.put("span_min", c.spanMin());
        row.put("span_max", c.spanMax());
        row.put("max_pattern_length", maxLength);
        row.put("size_fraction", p.sizeFraction());
        row.put("positions_fraction", p.positionsFraction());
        return row;
    }

    private static Map<String, Object> datasetRow(String name, QDatabase db, Point p) {
        long positions = 0;
        for (QSequence s : db.sequences()) {
            positions += s.length();
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("dataset", name);
        row.put("sequences_used", db.size());
        row.put("positions_used", positions);
        return row;
    }

    private static Map<String, Object> answerRow(Outcome o, Outcome exact) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("status", o.status());
        row.put("patterns_returned", o.heap() == null ? "" : o.heap().sortedDescending().size());
        row.put("topk_checksum", o.heap() == null ? "" : o.heap().checksum());
        row.put("shared_with_exact_topk", sharedWith(o, exact));
        Map<String, Object> counters = o.counters() == null ? Map.of() : o.counters().asRow();
        for (String key : List.of("candidates_generated", "selector_calls", "occurrences_enumerated",
                "nodes_visited", "pruned_by_bound", "skipped_exact_evaluation")) {
            row.put(key, counters.getOrDefault(key, ""));
        }
        return row;
    }

    /**
     * Every row carries the same columns, in the same order, whatever happened at
     * its point: the writer refuses a row whose schema differs, and it refuses by
     * throwing, which would end a run of many hours at its first unfinished cell.
     * The column list is read off the two producers themselves, not typed here, so
     * a column added to either cannot fall out of step with this runner.
     */
    private static final List<String> MEASURED_COLUMNS = measuredColumns();

    private static List<String> measuredColumns() {
        List<String> columns = new ArrayList<>(TimingProtocol.Measured
                .ofExternalTimings(null, new double[] {1.0}, 1).asRow("time").keySet());
        columns.add("time_over_budget");
        columns.add("time_ratio_to_exact");
        columns.add("separation_from_exact");
        columns.addAll(new MemoryMeter.Reading(0, 0, 0, 0, 1, true).asRow("memory").keySet());
        return List.copyOf(columns);
    }

    private static Map<String, Object> measuredRow(Outcome o, Outcome exact) {
        Map<String, Object> found = new LinkedHashMap<>();
        if (o.timing() != null) {
            found.putAll(o.timing().asRow("time"));
            found.put("time_over_budget", o.timing().overTime());
        }
        if (o.timing() != null && exact.timing() != null && o != exact) {
            found.put("time_ratio_to_exact", o.timing().meanMillis() / exact.timing().meanMillis());
            found.put("separation_from_exact", o.timing().separationFrom(exact.timing()).name());
        }
        if (o.memory() != null) {
            found.putAll(o.memory().asRow("memory"));
        }
        Map<String, Object> row = new LinkedHashMap<>();
        for (String column : MEASURED_COLUMNS) {
            row.put(column, found.getOrDefault(column, ""));
        }
        if (!MEASURED_COLUMNS.containsAll(found.keySet())) {
            Set<String> extra = new LinkedHashSet<>(found.keySet());
            extra.removeAll(MEASURED_COLUMNS);
            throw new IllegalStateException("measured columns " + extra + " are not in the fixed "
                    + "schema; they would be dropped from the file without a word");
        }
        return row;
    }

    private static String sharedWith(Outcome o, Outcome exact) {
        if (o.heap() == null || exact.heap() == null) {
            return "";
        }
        Set<Pattern> reference = new HashSet<>();
        for (TopKHeap.Entry e : exact.heap().sortedDescending()) {
            reference.add(e.pattern());
        }
        int shared = 0;
        for (TopKHeap.Entry e : o.heap().sortedDescending()) {
            if (reference.contains(e.pattern())) {
                shared++;
            }
        }
        return String.valueOf(shared);
    }

    private static void print(Point p, Arm arm, Outcome o, QDatabase db) {
        String mean = o.timing() == null ? "-" : String.format("%.1f", o.timing().meanMillis());
        String peak = o.memory() == null ? "-"
                : String.format("%.1f", o.memory().peakPoolSumBytes() / 1e6);
        Object nodes = o.counters() == null ? "-" : o.counters().asRow().get("nodes_visited");
        System.out.printf("%-6s %5d %5d %6.2f %6.2f  %-16s %-10s %10s %12s %14s %14s%n",
                String.join(";", p.axes()).replace("span-max", "s").replace("size", "n")
                        .replace("positions", "p"),
                p.k(), p.spanMax(), p.sizeFraction(), p.positionsFraction(), arm.name(), o.status(),
                o.heap() == null ? "-" : o.heap().sortedDescending().size(), nodes, mean, peak);
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Role of the tree the run writes into, read from the nearest
     * {@code .artifact-tree} at or above it. Found by the marker, not by the
     * directory name, so a tree added later is covered without editing this.
     */
    public static String treeRole(Path outputDir) throws java.io.IOException {
        Path dir = outputDir.toAbsolutePath().normalize();
        while (dir != null) {
            Path marker = dir.resolve(".artifact-tree");
            if (Files.isRegularFile(marker)) {
                for (String line : Files.readAllLines(marker)) {
                    String t = line.trim();
                    if (t.startsWith("role:")) {
                        return t.substring("role:".length()).trim();
                    }
                }
                return "unmarked";
            }
            dir = dir.getParent();
        }
        return "unmarked";
    }

    /**
     * Whether a run writing into a tree of this role may record a time or a memory
     * figure: always in a measurement tree, in an unmarked directory only when the
     * session declared the measurement machine, and never in any other tree.
     */
    public static boolean recordsTiming(String role, boolean measurementMachineDeclared) {
        return "measurement".equals(role) || ("unmarked".equals(role) && measurementMachineDeclared);
    }

    private static List<Integer> integers(String csv) {
        List<Integer> out = new ArrayList<>();
        for (String token : csv.split(",")) {
            out.add(Integer.parseInt(token.trim()));
        }
        return out;
    }

    private static List<Double> decimals(String csv) {
        List<Double> out = new ArrayList<>();
        for (String token : csv.split(",")) {
            out.add(Double.parseDouble(token.trim()));
        }
        return out;
    }

    private RunTraversalBaseline() {
    }
}
