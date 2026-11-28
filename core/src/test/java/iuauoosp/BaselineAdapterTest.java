// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.baseline.BaselineFormats;
import iuauoosp.baseline.ExternalProcessRunner;
import iuauoosp.baseline.HanpMinerAdapter;
import iuauoosp.baseline.HupMinerAdapter;
import iuauoosp.baseline.NettreePythonAdapter;
import iuauoosp.baseline.NosepAdapter;
import iuauoosp.baseline.TkusAdapter;
import iuauoosp.model.Constraints;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Format conversion and output parsing for the external baselines.
 *
 * <p>These tests run offline. The expected formats are those of the sample files
 * in the authors' repository, and the parser fixtures are output captured from
 * real runs of the published implementations, quoted verbatim. Testing a parser
 * against invented output only proves the parser matches the invention.
 */
class BaselineAdapterTest {

    private static QDatabase database() {
        return new QDatabase("toy",
                List.of(new QSequence(0, new int[]{2, 1, 3}, new double[]{4, 5, 6}),
                        new QSequence(1, new int[]{1, 1, 2}, new double[]{1, 2, 3})),
                Map.of(1, 9.0, 2, 2.0, 3, 9.0));
    }

    @Test
    void hupMinerFormatMatchesTheUpstreamSamples(@TempDir Path tmp) throws IOException {
        Path sequenceFile = BaselineFormats.writeHupMiner(database(), tmp, "toy");

        // SDB1.txt looks like "c -1 a -1 a -1 a -1", one item per -1 separator.
        List<String> lines = Files.readAllLines(sequenceFile);
        assertEquals("2 -1 1 -1 3 -1 ", lines.get(0));
        assertEquals("1 -1 1 -1 2 -1 ", lines.get(1));

        // The algorithm derives <dir>/utility/<name>_utility.txt, so the layout is
        // part of the interface rather than a convention chosen here.
        Path utilityFile = tmp.resolve("utility").resolve("toy_utility.txt");
        assertTrue(Files.exists(utilityFile));
        assertEquals(List.of("1 9", "2 2", "3 9"), Files.readAllLines(utilityFile));
    }

    @Test
    void nettreeFormatIsCharactersWithARecoverableMapping(@TempDir Path tmp) throws IOException {
        Path sequenceFile = BaselineFormats.writeNettreeCharacters(database(), tmp, "toy");
        assertEquals(List.of("bac", "aab"), Files.readAllLines(sequenceFile));

        List<String> map = Files.readAllLines(tmp.resolve("toy.itemmap"));
        assertTrue(map.get(0).startsWith("#"));
        assertEquals(List.of("a 1 9", "b 2 2", "c 3 9"), map.subList(1, map.size()));
    }

    /**
     * Aliasing two items onto one character would corrupt the baseline's results
     * in a way nothing downstream could detect, so the converter refuses.
     */
    @Test
    void characterFormatRefusesAnAlphabetItCannotRepresent() {
        int tooMany = 100;
        int[] items = new int[tooMany];
        double[] quantities = new double[tooMany];
        Map<Integer, Double> external = new java.util.HashMap<>();
        for (int i = 0; i < tooMany; i++) {
            items[i] = i + 1;
            quantities[i] = 1;
            external.put(i + 1, 1.0);
        }
        QDatabase wide = new QDatabase("wide",
                List.of(new QSequence(0, items, quantities)), external);
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> BaselineFormats.characterMapping(wide));
        assertTrue(thrown.getMessage().contains("aliasing"));
    }

    /** Fixture captured verbatim from a real HANP-Miner run on 2026-08-07. */
    private static final String HANP_OUTPUT = """
            -------- Results of  HANP_Miner  for  toy  --------
            b\tc\td\ta\t
            aa\tac\tad\tca\t

            ------------ Program Running Statistics ------------
            The number of frequent patterns: 12
            The time-consuming: 0.007 s.\s
            The number of calculation: 462
            Memory usage of the current process: 22.375 MB
            """;

    @Test
    void hanpOutputIsParsed(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("hanp-miner_result.txt"), HANP_OUTPUT);
        HanpMinerAdapter adapter = new HanpMinerAdapter(
                tmp, "toy", Constraints.unconstrained(), database());
        var completed = new ExternalProcessRunner.Completed(
                List.of("python", "driver.py"), 0, false, "", "", 60);

        var result = adapter.parse(completed, tmp);
        assertEquals(12L, result.patternCount());
        assertEquals(7L, result.reportedMillis());
        assertEquals((long) (22.375 * 1024 * 1024), result.reportedMemoryBytes());
        assertTrue(result.patterns().containsAll(List.of("b", "c", "d", "a", "aa", "ac")));
    }

    /** Fixture captured verbatim from a real HUP-Miner run on 2026-08-07. */
    private static final String HUP_OUTPUT = """
            AUNP-Miner: /tmp/toy.txt minau= 500 :
            Number of AUNP:7
            Memory usage:  0.515625
            Running time: 1500ms
            """;

    @Test
    void hupOutputIsParsed(@TempDir Path tmp) throws IOException {
        HupMinerAdapter adapter = new HupMinerAdapter(tmp.resolve("HUP-Miner.py"), "toy");
        var completed = new ExternalProcessRunner.Completed(
                List.of("python", "HUP-Miner.py"), 0, false, HUP_OUTPUT, "", 1600);

        var result = adapter.parse(completed, tmp);
        assertEquals(7L, result.patternCount());
        assertEquals(1500L, result.reportedMillis());
        assertEquals((long) (0.515625 * 1024 * 1024), result.reportedMemoryBytes());
    }

    /**
     * A process that did not finish must not yield a result. Reporting a run that
     * died of a wrong parameter as evidence about the problem turns the
     * experimenter's mistake into a claim.
     */
    @Test
    void aTimedOutRunCannotBeParsed(@TempDir Path tmp) {
        HupMinerAdapter adapter = new HupMinerAdapter(tmp.resolve("HUP-Miner.py"), "toy");
        var timedOut = new ExternalProcessRunner.Completed(
                List.of("python", "HUP-Miner.py"), -1, true, "AUNP-Miner: ...", "", 25000);
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> adapter.parse(timedOut, tmp));
        assertTrue(thrown.getMessage().contains("timedOut=true"));
    }

    @Test
    void spmfFormatCarriesTheOccurrenceUtility(@TempDir Path tmp) throws IOException {
        // Unlike the non-overlapping baselines, this format has a slot for
        // u(x)*q(x,p,i), so the conversion loses nothing.
        Path file = BaselineFormats.writeSpmfQSequence(database(), tmp, "toy");
        assertEquals(List.of(
                        "2[8] -1 1[45] -1 3[54] -1 -2 SUtility:107",
                        "1[9] -1 1[18] -1 2[6] -1 -2 SUtility:33"),
                Files.readAllLines(file));
    }

    @Test
    void spmfFormatRefusesNonIntegralUtilities(@TempDir Path tmp) {
        QDatabase fractional = new QDatabase("frac",
                List.of(new QSequence(0, new int[]{1}, new double[]{0.5})),
                Map.of(1, 1.0));
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> BaselineFormats.writeSpmfQSequence(fractional, tmp, "frac"));
        assertTrue(thrown.getMessage().contains("Scale the utilities"));
    }

    /** Fixture captured verbatim from a real NOSEP run on 2026-08-07. */
    private static final String NOSEP_OUTPUT = """
            -------- Results of  NOSEP  for  toy  --------
            f\tb\tr\to\ti\t

            ------------ Program Running Statistics ------------
            The number of frequent patterns: 20
            The time-consuming: 0.033 s.\s
            The number of calculation: 210
            Memory usage of the current process: 12.4218 MB
            """;

    @Test
    void nosepOutputIsParsed(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("nosep_result.txt"), NOSEP_OUTPUT);
        NosepAdapter adapter = new NosepAdapter(tmp, "toy", new Constraints(0, 3, 1, Integer.MAX_VALUE - 1));
        var completed = new ExternalProcessRunner.Completed(
                List.of("python", "driver.py"), 0, false, "", "", 60);
        var result = adapter.parse(completed, tmp);
        assertEquals(20L, result.patternCount());
        assertEquals(33L, result.reportedMillis());
        assertTrue(result.patterns().containsAll(List.of("f", "b", "r")));
    }

    /**
     * These implementations take maxgap as a real parameter driving their cost.
     * Handing them an unbounded value makes NOSEP fail inside its gap handling
     * and HANP-Miner run without finishing, so the adapter refuses up front.
     */
    @Test
    void nettreeAdaptersRefuseAnUnboundedGap(@TempDir Path tmp) {
        NosepAdapter adapter = new NosepAdapter(tmp, "toy", Constraints.unconstrained());
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> adapter.command(Path.of("python"), tmp.resolve("toy.txt"), 10));
        assertTrue(thrown.getMessage().contains("maxgap"));
        assertTrue(NettreePythonAdapter.MAX_REPRESENTABLE_GAP > 0);
    }

    @Test
    void nettreeAdaptersRefuseAFiniteSpan(@TempDir Path tmp) {
        NosepAdapter adapter = new NosepAdapter(tmp, "toy", new Constraints(0, 3, 2, 8));
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> adapter.command(Path.of("python"), tmp.resolve("toy.txt"), 10));
        assertTrue(thrown.getMessage().contains("no span constraint"));
    }

    /**
     * Fixture captured verbatim from a real TKUS run on 2026-08-07, ANSI colour
     * escapes included, because stripping them is part of what the parser does.
     */
    private static final String TKUS_OUTPUT =
            "============= \u001b[38;5;209mTKUS ALGORITHM\u001b[0m STATISTICS =============\n"
            + " Total time     ~ \u001b[32m11.00 ms / 0.01 s\u001b[0m\n"
            + " Memory (peak)  ~ \u001b[38;5;190m3.00 MB\u001b[0m\n"
            + " Patterns found : \u001b[38;5;9m10\u001b[0m\n"
            + " minUtility     : \u001b[38;5;214m388\u001b[0m\n"
            + " Candidates pruned (total) : \u001b[31m1540\u001b[0m\n"
            + " Candidates total          : \u001b[37m1881\u001b[0m\n";

    @Test
    void tkusOutputIsParsedAndItsInvariantCountersRecovered(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("toy_tkus_patterns.txt"),
                "<(7)(18)(19)(5)(4)>:431\n<(7)(8)(19)(5)(4)>:409\n");
        TkusAdapter adapter = new TkusAdapter(tmp, "toy");
        var completed = new ExternalProcessRunner.Completed(
                List.of("java", "TkusRunner"), 0, false, TKUS_OUTPUT, "", 43);

        var result = adapter.parse(completed, tmp);
        assertEquals(10L, result.patternCount());
        assertEquals(11L, result.reportedMillis());
        assertEquals(3L * 1024 * 1024, result.reportedMemoryBytes());
        assertEquals(2, result.patterns().size());

        // Machine-invariant counters survive the implementation confound that
        // runtime does not, so they are the part of an external comparison a
        // reader can act on.
        assertEquals(List.of("tkus_min_utility=388", "tkus_candidates_total=1881",
                "tkus_pruned_total=1540"), adapter.invariantCounters(completed));
    }

    /** Bisection converges on the threshold giving the requested result-set size. */
    @Test
    void thresholdCalibrationFindsTheMatchingResultSetSize() {
        // Monotone stand-in: pattern count falls as the threshold rises.
        var calibration = ExternalProcessRunner.calibrateThreshold(
                threshold -> Math.max(0L, Math.round(1000 - threshold)),
                20L, 0.0, 2000.0, 40);
        assertTrue(calibration.converged(), "the search should reach the target exactly here");
        assertEquals(20L, calibration.patternCount());
        assertEquals(980.0, calibration.threshold(), 1.0);
    }

    @Test
    void nonConvergentCalibrationSaysSo() {
        // Count never reaches the target, so the result must not look exact.
        var calibration = ExternalProcessRunner.calibrateThreshold(
                threshold -> threshold < 100 ? 5000L : 0L, 20L, 0.0, 2000.0, 12);
        assertTrue(!calibration.converged());
    }
}
