// SPDX-License-Identifier: MIT
package iuauoosp.baseline;

import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;

import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Converters from the internal quantitative format to the input formats the
 * external baselines expect.
 *
 * <p>Both formats were read off the authors' own repository rather than
 * reconstructed from the papers, on 2026-08-07. The exact sample files are cited
 * in each method so a later reader can re-check them instead of trusting this
 * comment.
 *
 * <h2>What is necessarily lost in conversion</h2>
 * Every one of these baselines carries a single utility value per item and no
 * per-position quantity. Writing a quantitative database into their format
 * therefore <b>discards the internal utility</b>; there is nowhere to put it.
 * That is not a defect of the converter, it is the modelling gap the work is
 * about, and it is the reason a comparison against them measures a different
 * model rather than a slower implementation of the same one. The external
 * utility handed over is u(x) alone, so the baseline sees the configuration this
 * project calls {@code IUOO-q1}.
 */
public final class BaselineFormats {

    private BaselineFormats() {
    }

    /**
     * Format of {@code HUP-Miner/Databases/SDB*.txt}: one sequence per line, one
     * itemset per {@code -1} separator, items inside an itemset separated by
     * spaces. Sample line from {@code SDB1.txt}: {@code c -1 a -1 a -1 a -1}.
     * Single-item sequences therefore emit one item per separator.
     *
     * <p>The companion utility file is {@code <name>_utility.txt}, one
     * {@code item utility} pair per line, as in {@code SDB1_utility.txt}. The
     * algorithm derives its path as {@code <dir>/utility/<name>_utility.txt}, so
     * the directory layout is part of the interface and is created here.
     *
     * @return the sequence file that should be handed to the algorithm
     */
    public static Path writeHupMiner(QDatabase db, Path directory, String name) throws IOException {
        Path utilityDirectory = directory.resolve("utility");
        Files.createDirectories(utilityDirectory);
        Path sequenceFile = directory.resolve(name + ".txt");
        Path utilityFile = utilityDirectory.resolve(name + "_utility.txt");

        try (Writer writer = Files.newBufferedWriter(sequenceFile)) {
            for (QSequence s : db.sequences()) {
                for (int p = 0; p < s.length(); p++) {
                    writer.write(Integer.toString(s.itemAt(p)));
                    writer.write(" -1 ");
                }
                writer.write("\n");
            }
        }
        try (Writer writer = Files.newBufferedWriter(utilityFile)) {
            for (int item : alphabetOf(db)) {
                writer.write(item + " " + formatUtility(db.externalUtility(item)) + "\n");
            }
        }
        return sequenceFile;
    }

    /**
     * Format of {@code HANP-Miner/DataSet/*.txt} and the HAOP-Miner datasets: one
     * sequence per line as a bare character string, as in {@code DNA1.txt} whose
     * first line begins {@code gaattcatcagccatggcagtttcataat}.
     *
     * <p>Items are integers here and characters there, so a mapping is needed. It
     * is written alongside as {@code <name>.itemmap} so that patterns reported by
     * the baseline can be translated back; a comparison of pattern sets is
     * impossible without it.
     *
     * <p>The alphabet is capped by the number of usable characters. Exceeding it
     * throws rather than silently aliasing two items onto one character, which
     * would corrupt the baseline's results in a way no later check would catch.
     */
    public static Path writeNettreeCharacters(QDatabase db, Path directory, String name)
            throws IOException {
        Files.createDirectories(directory);
        Map<Integer, Character> mapping = characterMapping(db);
        Path sequenceFile = directory.resolve(name + ".txt");
        Path mapFile = directory.resolve(name + ".itemmap");

        try (Writer writer = Files.newBufferedWriter(sequenceFile)) {
            for (QSequence s : db.sequences()) {
                for (int p = 0; p < s.length(); p++) {
                    writer.write(mapping.get(s.itemAt(p)));
                }
                writer.write("\n");
            }
        }
        try (Writer writer = Files.newBufferedWriter(mapFile)) {
            writer.write("# character item external_utility\n");
            for (Map.Entry<Integer, Character> entry : mapping.entrySet()) {
                writer.write(entry.getValue() + " " + entry.getKey() + " "
                        + formatUtility(db.externalUtility(entry.getKey())) + "\n");
            }
        }
        return sequenceFile;
    }

    /**
     * SPMF quantitative-sequence format, the input of the USpan/TKUS line. Read
     * from a real dataset of the sibling project on 2026-08-07; its first line is
     * {@code 1[1] 2[4] -1 3[10] -1 6[9] -1 7[2] -1 1[1] -1 -2 SUtility:27}.
     * Tokens are {@code item[utility]}, {@code -1} closes an itemset, {@code -2}
     * closes the sequence, and the last token carries the sequence total.
     *
     * <p><b>This conversion is lossless</b>, unlike the ones for the
     * non-overlapping baselines. The bracketed value is the utility of that
     * <em>occurrence</em>, so it carries u(x) times q(x,p,i) and the internal
     * utility survives. That is the whole difference between the two baseline
     * groups: the quantitative line shares this model and differs in the
     * constraint, while the non-overlapping line shares the constraint and
     * cannot express the model.
     *
     * <p>The reader parses utilities with {@code Integer.parseInt}, so a
     * non-integral occurrence utility cannot be represented. Rounding it here
     * would quietly change the quantity being measured, so this method refuses
     * instead and asks the caller to scale deliberately.
     */
    public static Path writeSpmfQSequence(QDatabase db, Path directory, String name)
            throws IOException {
        Files.createDirectories(directory);
        Path file = directory.resolve(name + ".txt");
        try (Writer writer = Files.newBufferedWriter(file)) {
            for (QSequence s : db.sequences()) {
                long sequenceUtility = 0;
                StringBuilder line = new StringBuilder();
                for (int p = 0; p < s.length(); p++) {
                    int item = s.itemAt(p);
                    double utility = db.externalUtility(item) * s.quantityAt(p);
                    if (Math.abs(utility - Math.rint(utility)) > 1e-9) {
                        throw new IllegalArgumentException(
                                "Occurrence utility " + utility + " at position " + p
                                        + " of sequence " + s.sequenceId() + " is not integral, and "
                                        + "the SPMF reader parses integers. Scale the utilities "
                                        + "explicitly and record the factor; do not let rounding "
                                        + "change the quantity being measured.");
                    }
                    long rounded = Math.round(utility);
                    sequenceUtility += rounded;
                    line.append(item).append('[').append(rounded).append("] -1 ");
                }
                writer.write(line.toString());
                writer.write("-2 SUtility:" + sequenceUtility + "\n");
            }
        }
        return file;
    }

    /** Deterministic item-to-character mapping, ascending by item identifier. */
    public static Map<Integer, Character> characterMapping(QDatabase db) {
        List<Integer> alphabet = alphabetOf(db);
        String usable = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        if (alphabet.size() > usable.length()) {
            throw new IllegalArgumentException(
                    "The character-sequence baselines cannot represent " + alphabet.size()
                            + " distinct items; at most " + usable.length()
                            + " fit. Restrict the dataset deliberately and say so, rather than "
                            + "aliasing two items onto one character.");
        }
        Map<Integer, Character> mapping = new LinkedHashMap<>();
        for (int i = 0; i < alphabet.size(); i++) {
            mapping.put(alphabet.get(i), usable.charAt(i));
        }
        return mapping;
    }

    private static List<Integer> alphabetOf(QDatabase db) {
        TreeSet<Integer> items = new TreeSet<>();
        for (QSequence s : db.sequences()) {
            for (int p = 0; p < s.length(); p++) {
                items.add(s.itemAt(p));
            }
        }
        return new ArrayList<>(items);
    }

    /**
     * Utilities are written as integers when they are integral, because the
     * upstream utility files hold integers and a decimal point could be parsed
     * differently or not at all.
     */
    private static String formatUtility(double utility) {
        if (utility == Math.rint(utility) && !Double.isInfinite(utility)) {
            return Long.toString((long) utility);
        }
        return Double.toString(utility);
    }
}
