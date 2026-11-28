// SPDX-License-Identifier: MIT
package iuauoosp.baseline;

import iuauoosp.model.QDatabase;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A baseline that runs as a separate program rather than through this codebase.
 *
 * <h2>What an external comparison can and cannot show</h2>
 * Configurations built inside this project — {@code IUOO-q1}, greedy selection,
 * the endpoint recurrence, {@code HANP+IU-greedy} — share every data structure
 * with the proposed method, so a difference between them isolates the algorithm.
 * An external program shares nothing: different language, different runtime,
 * different data structures, different author. A runtime difference against it
 * confounds the algorithm with the implementation and must be reported as such.
 *
 * <p>What the external run <em>is</em> good for is the semantic comparison: which
 * patterns each model considers valuable, and how many candidates each has to
 * touch. Those are machine-invariant and survive the confound.
 *
 * <h2>Threshold, not top-k</h2>
 * Both published non-overlapping average-utility miners take a minimum
 * average-utility threshold, not a k. Their measure is also on a different scale
 * from the one here, since theirs has no internal utility. Comparing at equal
 * numeric thresholds would therefore compare nothing. The protocol is instead to
 * calibrate the baseline's threshold so that it returns the same number of
 * patterns as the top-k run, and to record the calibrated value alongside the
 * result. See {@link ExternalProcessRunner#calibrateThreshold}.
 */
public interface ExternalBaseline {

    /** Identifier used in result rows; must match the name used in the paper. */
    String name();

    /**
     * Writes the database in the format this baseline reads.
     *
     * @return the file to hand to the program
     */
    Path prepareInput(QDatabase db, Path workingDirectory) throws IOException;

    /** Command line for one run at the given minimum average-utility threshold. */
    List<String> command(Path interpreterOrExecutable, Path inputFile, double threshold);

    /** Extracts the reported figures from what the program printed or wrote. */
    Result parse(ExternalProcessRunner.Completed completed, Path workingDirectory) throws IOException;

    /**
     * Figures recovered from an external run. Every field is optional because no
     * two of these programs report the same set, and a field the program did not
     * report must stay absent rather than be filled with a plausible number.
     *
     * @param patternCount        number of patterns returned, if reported
     * @param reportedMillis      runtime as the program itself measured it, if reported
     * @param reportedMemoryBytes memory as the program itself measured it, if reported
     * @param patterns            the patterns themselves, for the semantic comparison
     */
    record Result(Long patternCount,
                  Long reportedMillis,
                  Long reportedMemoryBytes,
                  List<String> patterns) {

        public Map<String, Object> asRow() {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("external_pattern_count", patternCount == null ? "" : patternCount);
            row.put("external_reported_ms", reportedMillis == null ? "" : reportedMillis);
            row.put("external_reported_memory_bytes",
                    reportedMemoryBytes == null ? "" : reportedMemoryBytes);
            return row;
        }
    }
}
