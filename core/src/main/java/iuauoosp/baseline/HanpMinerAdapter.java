// SPDX-License-Identifier: MIT
package iuauoosp.baseline;

import iuauoosp.model.Constraints;
import iuauoosp.model.QDatabase;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Adapter for HANP-Miner, published at
 * {@code wuc567/Pattern-Mining/HANP-Miner/Python/HANP_Miner.py}.
 *
 * <h2>Two things the published implementation hard-codes</h2>
 * Read from the source on 2026-08-07, and both discovered by running it rather
 * than by reading the paper:
 *
 * <ol>
 *   <li><b>The item utilities are literals in {@code min_freItem}</b>:
 *       {@code my_dict['a']=3, ['g']=6, ['c']=6, ['t']=4}. There is no utility
 *       file and no parameter. On any other alphabet the program raises
 *       {@code KeyError} on the first unknown character.</li>
 *   <li><b>The pruning bound uses the literal 6</b> as the largest item utility,
 *       in {@code uphupval = <count> * 6}, twice. Six is the maximum of that
 *       hard-coded table. Run on a dataset whose largest item utility exceeds
 *       six, the program still executes, but its upper bound under-estimates and
 *       it prunes patterns it should keep. That failure is silent, which makes it
 *       far more dangerous than the first.</li>
 * </ol>
 *
 * <p>Comparing on anything but their DNA data therefore requires editing their
 * source. This adapter does that on a <b>copy</b> in the run's working directory;
 * the upstream tree is read and never modified. Both substitutions are checked to
 * have matched the expected number of sites and the run aborts otherwise, so an
 * upstream change cannot leave the baseline quietly running with DNA utilities
 * and a stale constant. The patch is recorded next to the results: a modified
 * baseline that is not declared is not a baseline.
 *
 * <p>Its measure is support times summed item utilities divided by pattern
 * length, with one utility per item and no per-position quantity, so converting a
 * quantitative database discards the internal utility. That gap is not patchable
 * and has to be reported.
 */
public final class HanpMinerAdapter extends NettreePythonAdapter {

    private static final Pattern UTILITY_LITERAL =
            Pattern.compile("(?m)^[ \\t]*my_dict\\['[^']+'\\][ \\t]*=[ \\t]*[0-9.]+[ \\t]*\\r?\\n");
    private static final Pattern BOUND_CONSTANT =
            Pattern.compile("uphupval[ \\t]*=[ \\t]*([A-Za-z_][A-Za-z0-9_\\[\\]().]*)[ \\t]*\\*[ \\t]*6\\b");

    private final QDatabase db;

    public HanpMinerAdapter(Path moduleDirectory, String datasetName,
                            Constraints constraints, QDatabase db) {
        super(moduleDirectory, datasetName, constraints);
        this.db = db;
    }

    @Override
    public String name() {
        return "HANP-Miner";
    }

    @Override
    protected String moduleFileName() {
        return "HANP_Miner.py";
    }

    @Override
    protected String entryPointName() {
        return "HANP_Miner";
    }

    @Override
    protected Path prepareModule(Path workingDirectory) throws IOException {
        Path source = moduleDirectory.resolve(moduleFileName());
        String text = Files.readString(source);

        Map<Integer, Character> mapping = BaselineFormats.characterMapping(db);
        StringBuilder assignments = new StringBuilder();
        double maxUtility = 0;
        for (Map.Entry<Integer, Character> entry : mapping.entrySet()) {
            double utility = db.externalUtility(entry.getKey());
            maxUtility = Math.max(maxUtility, utility);
            assignments.append('\t').append("my_dict['").append(entry.getValue())
                    .append("'] = ").append(utility).append('\n');
        }

        Matcher utilityMatcher = UTILITY_LITERAL.matcher(text);
        int utilitySites = 0;
        StringBuilder rebuilt = new StringBuilder();
        while (utilityMatcher.find()) {
            utilitySites++;
            utilityMatcher.appendReplacement(rebuilt,
                    utilitySites == 1 ? Matcher.quoteReplacement(assignments.toString()) : "");
        }
        utilityMatcher.appendTail(rebuilt);
        if (utilitySites == 0) {
            throw new IllegalStateException(
                    "Expected hard-coded my_dict assignments in " + source
                            + " and found none. The upstream file changed; re-read it before "
                            + "running the baseline, do not assume the old shape.");
        }

        Matcher boundMatcher = BOUND_CONSTANT.matcher(rebuilt.toString());
        StringBuilder patchedText = new StringBuilder();
        int boundSites = 0;
        while (boundMatcher.find()) {
            boundSites++;
            boundMatcher.appendReplacement(patchedText, Matcher.quoteReplacement(
                    "uphupval = " + boundMatcher.group(1) + " * " + maxUtility));
        }
        boundMatcher.appendTail(patchedText);
        if (boundSites != 2) {
            throw new IllegalStateException(
                    "Expected exactly two occurrences of the hard-coded upper-bound constant 6 in "
                            + source + " but found " + boundSites
                            + ". Leaving it stale would make the baseline prune unsoundly on any "
                            + "dataset whose largest item utility exceeds six, and it would do so "
                            + "without any error.");
        }

        Path patched = workingDirectory.resolve("HANP_Miner_patched.py");
        Files.writeString(patched, patchedText.toString());
        Files.writeString(workingDirectory.resolve("HANP_Miner_patch.txt"),
                "Patched copy of " + iuauoosp.instrument.RunMetadata.portable(source) + "\n"
                        + "Upstream is read only and never modified.\n"
                        + "1. Replaced " + utilitySites + " hard-coded my_dict assignments with the "
                        + mapping.size() + " item utilities of this database.\n"
                        + "2. Replaced the hard-coded upper-bound constant 6 at " + boundSites
                        + " sites with the actual maximum item utility " + maxUtility + ".\n"
                        + "Both substitutions must be declared in the paper: an undeclared modified "
                        + "baseline is not a baseline.\n");
        return patched;
    }
}
