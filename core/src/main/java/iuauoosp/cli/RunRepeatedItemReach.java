// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import iuauoosp.compare.RankingComparison;
import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.instrument.ResultWriter;
import iuauoosp.instrument.RunMetadata;
import iuauoosp.io.DatabaseLoader;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.OccurrenceEnumerator;
import iuauoosp.select.NonOverlappingSelector;
import iuauoosp.select.OccurrenceSelector;
import iuauoosp.select.SelectionResult;
import iuauoosp.select.WmnosWindowDP;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Can a pattern that repeats an item reach the top-k at all?
 *
 * <p>A companion run compared the two compatibility conditions by mining twice.
 * On the retail database it returned Jaccard and Kendall tau of exactly one,
 * and the fraction of compared patterns that repeat an item was exactly zero.
 * The second number disqualifies the first: the characterisation forces the two
 * conditions to agree on patterns whose items are pairwise distinct, so nothing
 * was tested. That run stopped at pattern length two because the arm without
 * pruning cannot search a forty-thousand-symbol alphabet, which leaves the
 * question open in the worst way — the zero might be a property of the data or
 * an artefact of the length cap.
 *
 * <p>Searching harder is the expensive way to close it, and it is not needed.
 * The question is not what the whole ranking looks like; it is whether any
 * repeated-item pattern clears the bar. So this runner
 *
 * <ol>
 *   <li>mines the one-off arm normally, with pruning, and takes the k-th score
 *       as the bar;</li>
 *   <li>enumerates <em>every</em> pattern up to the length cap that repeats an
 *       item and actually occurs, by scanning the sequences directly;</li>
 *   <li>scores each of them exactly under both conditions and compares the
 *       largest against the bar.</li>
 * </ol>
 *
 * <p>Step two is what makes the answer complete rather than a sample: if the
 * best repeated-item pattern in the entire database scores below the bar under
 * the <em>inflated</em> rule, then none of them enters either ranking, and the
 * agreement of the two conditions on this database is explained rather than
 * observed. The count of such patterns is printed beside the verdict, because a
 * verdict over zero candidates would be the same empty check again.
 *
 * <p>A second dataset acts as the positive control. On a small alphabet the
 * repeated-item patterns are expected to clear the bar comfortably; a run in
 * which they do not has a broken enumerator rather than an interesting finding.
 */
public final class RunRepeatedItemReach {

    public static void main(String[] args) throws Exception {
        Args parsed = Args.parse(args);
        Path sequenceFile = Path.of(parsed.require("sequences"));
        Path utilityFile = Path.of(parsed.require("utilities"));
        String datasetName = parsed.get("dataset", sequenceFile.getFileName().toString());
        Path outputDir = Path.of(parsed.get("out", "results"));

        int gapMax = parsed.getInt("gap-max", 0);
        Constraints constraints = new Constraints(
                parsed.getInt("gap-min", 0), gapMax,
                parsed.getInt("span-min", 1), parsed.getInt("span-max", 8));
        if (!NonOverlappingSelector.hasLinearOptimum(constraints)) {
            throw new IllegalArgumentException(
                    "This runner needs gapMax=0, where both optima are exact.");
        }
        int k = parsed.getInt("k", 50);
        int maxPatternLength = parsed.getInt("max-pattern-length", 4);

        QDatabase db = DatabaseLoader.load(datasetName, sequenceFile, utilityFile);

        // Step 1 - the bar. The one-off arm is the project's own configuration and
        // is mined with its usual pruning, so this is the ranking the paper
        // reports, not a weakened version of it.
        MinerConfig config = new MinerConfig();
        config.constraints = constraints;
        config.k = k;
        config.maxPatternLength = maxPatternLength;
        RankingComparison.Scored oneOff = RankingComparison.mine(db, config);
        List<Pattern> ranking = oneOff.ranking();
        double bar = ranking.isEmpty() ? 0.0
                : oneOff.scoreOf(ranking.get(ranking.size() - 1));
        long repeatedInTopK = ranking.stream().filter(RunRepeatedItemReach::repeatsAnItem).count();

        // Step 2 - every repeated-item pattern that occurs. With contiguous
        // occurrences a pattern occurs exactly when some window of the sequence
        // equals it, so one scan over all windows enumerates them all.
        Set<Pattern> candidates = enumerateRepeatedItemPatterns(db, maxPatternLength);

        // Step 3 - score them exactly under both conditions.
        PositionDictionary dictionary = PositionDictionary.build(db);
        OccurrenceEnumerator enumerator =
                new OccurrenceEnumerator(dictionary, constraints, true, new Counters());
        OccurrenceSelector oneOffSelector = new WmnosWindowDP(constraints);
        OccurrenceSelector nonOverlappingSelector = new NonOverlappingSelector(constraints);

        List<Row> rows = new ArrayList<>();
        for (Pattern p : candidates) {
            double oneOffTotal = 0;
            double nonOverlappingTotal = 0;
            long occurrences = 0;
            for (QSequence s : db.sequences()) {
                List<Occurrence> occ = enumerator.enumerate(p, s);
                if (occ.isEmpty()) {
                    continue;
                }
                occurrences += occ.size();
                SelectionResult a = oneOffSelector.select(occ, false);
                SelectionResult b = nonOverlappingSelector.select(occ, false);
                oneOffTotal += a.totalUtility();
                nonOverlappingTotal += b.totalUtility();
            }
            if (occurrences == 0) {
                continue;
            }
            int m = p.length();
            rows.add(new Row(describe(p), m, occurrences,
                    oneOffTotal / m, nonOverlappingTotal / m));
        }
        rows.sort(Comparator.comparingDouble(Row::nonOverlappingAu).reversed());

        long clearingBar = rows.stream().filter(r -> r.nonOverlappingAu() >= bar).count();
        double bestNonOverlapping = rows.isEmpty() ? 0.0 : rows.get(0).nonOverlappingAu();

        RunMetadata metadata = RunMetadata.create("repeated-item-reach", parsed.get("label", ""));
        metadata.put("question", "can a repeated-item pattern reach the top-k");
        metadata.put("dataset", datasetName);
        metadata.put("sequence_file", sequenceFile.toAbsolutePath().toString());
        metadata.put("gap_max", String.valueOf(gapMax));
        metadata.put("measurement_class", "result property; machine-invariant, no timing");
        metadata.put("completeness", "every repeated-item pattern that occurs is scored, "
                + "not a sample; the count is reported as the denominator");
        Path runDir = outputDir.resolve(metadata.runId());
        metadata.writeTo(runDir);

        System.out.println("run_id=" + metadata.runId());
        System.out.printf("dataset=%s  k=%d  maxPatternLength=%d  gap=[%d,%d]%n",
                datasetName, k, maxPatternLength, constraints.gapMin(), constraints.gapMax());
        System.out.printf("top-k bar (k-th average utility)        : %.4f%n", bar);
        System.out.printf("repeated-item patterns already in top-k : %d / %d%n",
                repeatedInTopK, ranking.size());
        System.out.printf("repeated-item patterns that occur       : %d%n", rows.size());
        if (rows.isEmpty()) {
            System.out.println("VERDICT: no candidate at all — the comparison cannot be run here, "
                    + "and any agreement between the two conditions is forced, not measured.");
        } else {
            System.out.printf("best of them under the INFLATED rule    : %.4f  (%s)%n",
                    bestNonOverlapping, rows.get(0).pattern());
            System.out.printf("how many clear the bar                  : %d / %d%n",
                    clearingBar, rows.size());
            System.out.println(clearingBar == 0
                    ? "VERDICT: none reaches the top-k even when inflated, so the two conditions "
                      + "agree on this database for a measured reason."
                    : "VERDICT: repeated-item patterns do reach the top-k, so the condition "
                      + "is live on this database.");
            System.out.println();
            System.out.printf("  %-16s %6s %10s %14s %14s %10s%n",
                    "pattern", "len", "occ", "AU one-off", "AU nonoverl.", "ratio");
            for (Row r : rows.subList(0, Math.min(8, rows.size()))) {
                System.out.printf("  %-16s %6d %10d %14.4f %14.4f %10.4f%n",
                        r.pattern(), r.length(), r.occurrences(), r.oneOffAu(),
                        r.nonOverlappingAu(),
                        r.oneOffAu() > 0 ? r.nonOverlappingAu() / r.oneOffAu() : Double.NaN);
            }
        }

        try (ResultWriter out = new ResultWriter(runDir.resolve("raw_results.csv"), metadata)) {
            for (Row r : rows) {
                Map<String, Object> configuration = new LinkedHashMap<>();
                configuration.put("dataset", datasetName);
                configuration.put("k", k);
                configuration.put("pattern", r.pattern());
                Map<String, Object> properties = new LinkedHashMap<>();
                properties.put("pattern_length", r.length());
                properties.put("occurrences", r.occurrences());
                properties.put("au_one_off", r.oneOffAu());
                properties.put("au_nonoverlapping", r.nonOverlappingAu());
                properties.put("clears_bar_when_inflated", r.nonOverlappingAu() >= bar);
                Map<String, Object> globals = new LinkedHashMap<>();
                globals.put("top_k_bar", bar);
                globals.put("repeated_item_patterns_that_occur", rows.size());
                globals.put("repeated_item_patterns_clearing_bar", clearingBar);
                globals.put("repeated_item_patterns_in_top_k", repeatedInTopK);
                out.writeRow(configuration, properties, globals, Map.of());
            }
        }
        System.out.println("artifact=" + runDir);
    }

    private record Row(String pattern, int length, long occurrences,
                       double oneOffAu, double nonOverlappingAu) {
    }

    /**
     * Every contiguous window whose items are not pairwise distinct, taken as a
     * pattern. Complete for {@code gapMax == 0} because an occurrence is then a
     * window, so a pattern occurs if and only if it equals some window.
     */
    private static Set<Pattern> enumerateRepeatedItemPatterns(QDatabase db, int maxLength) {
        Set<Pattern> found = new LinkedHashSet<>();
        for (QSequence s : db.sequences()) {
            int n = s.length();
            for (int start = 0; start < n; start++) {
                for (int m = 2; m <= maxLength && start + m <= n; m++) {
                    int[] items = new int[m];
                    for (int j = 0; j < m; j++) {
                        items[j] = s.itemAt(start + j);
                    }
                    if (hasRepeat(items)) {
                        found.add(new Pattern(items));
                    }
                }
            }
        }
        return found;
    }

    private static boolean hasRepeat(int[] items) {
        for (int i = 0; i < items.length; i++) {
            for (int j = i + 1; j < items.length; j++) {
                if (items[i] == items[j]) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean repeatsAnItem(Pattern p) {
        int[] items = new int[p.length()];
        for (int i = 0; i < items.length; i++) {
            items[i] = p.itemAt(i);
        }
        return hasRepeat(items);
    }

    private static String describe(Pattern p) {
        StringBuilder sb = new StringBuilder();
        for (int j = 0; j < p.length(); j++) {
            if (j > 0) {
                sb.append('-');
            }
            sb.append(p.itemAt(j));
        }
        return sb.toString();
    }

    private RunRepeatedItemReach() {
    }
}
