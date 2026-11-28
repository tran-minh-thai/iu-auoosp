// SPDX-License-Identifier: MIT
package iuauoosp.instrument;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes self-describing raw result rows.
 *
 * <p>Rules this class enforces rather than documents:
 * <ul>
 *   <li>every row repeats the full configuration, so no parameter lives in a
 *       column name or in a file name;</li>
 *   <li>every ratio-valued parameter is written next to its absolute
 *       counterpart, because the two answer different questions once the
 *       dataset size changes;</li>
 *   <li>every row carries the {@code run_id}, so rows from two runs cannot sit
 *       side by side in one table unnoticed;</li>
 *   <li>column order is fixed by the first row and later rows are checked
 *       against it, so a silently added field cannot shift a whole column.</li>
 * </ul>
 *
 * <p>These files are the only source of truth for numbers in the paper. Tables
 * and figures are derived products and must never be used to check a number.
 */
public final class ResultWriter implements AutoCloseable {

    private final Writer writer;
    private final RunMetadata metadata;
    private final Path file;
    private List<String> header;
    private long rowsWritten;

    public ResultWriter(Path file, RunMetadata metadata) {
        this.metadata = metadata;
        this.file = file;
        try {
            Files.createDirectories(file.getParent());
            this.writer = Files.newBufferedWriter(file,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * @param configuration     scenario, dataset, algorithm, flags, k, gap, span, seed, repetition index
     * @param datasetProperties measured characteristics of the input actually loaded
     * @param counters          machine-invariant measurements
     * @param timings           machine-dependent measurements
     */
    public void writeRow(Map<String, Object> configuration,
                         Map<String, Object> datasetProperties,
                         Map<String, Object> counters,
                         Map<String, Object> timings) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("run_id", metadata.runId());
        row.put("scenario", metadata.scenario());
        row.putAll(configuration);
        row.putAll(datasetProperties);
        row.putAll(counters);
        row.putAll(timings);

        try {
            if (header == null) {
                header = new ArrayList<>(row.keySet());
                writer.write(String.join(",", header));
                writer.write('\n');
            } else if (!header.equals(new ArrayList<>(row.keySet()))) {
                throw new IllegalStateException(
                        "Row schema changed mid-file. Expected " + header + " but got " + row.keySet()
                                + ". Fix the caller; do not let columns shift.");
            }
            List<String> values = new ArrayList<>(header.size());
            for (String key : header) {
                values.add(escape(row.get(key)));
            }
            writer.write(String.join(",", values));
            writer.write('\n');
            writer.flush();
            rowsWritten++;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String escape(Object value) {
        String s = String.valueOf(value);
        if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0) {
            return '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }

    /**
     * Closes the file and then <em>reads it back</em> to confirm the rows are
     * really there.
     *
     * <p>This is not defensive programming for its own sake. Twice now a run has
     * printed a full table to the console, printed the path of its result file,
     * and left a zero-byte file behind: the project directory lives on a Google
     * Drive mount, and the mount discarded the content despite a {@code flush()}
     * after every row and a clean {@code close()}. Nothing in the output said so,
     * and one of those losses went unnoticed across a whole session.
     *
     * <p>A silent zero-byte result file is the worst possible failure for this
     * project — every number in the paper is supposed to be re-readable from
     * these files. Turning it into a thrown exception costs one stat call.
     */
    @Override
    public void close() {
        try {
            writer.close();
            if (rowsWritten > 0 && Files.size(file) == 0) {
                throw new IllegalStateException(
                        "Wrote " + rowsWritten + " row(s) to " + file + " but the file reads back "
                                + "as empty. The filesystem discarded the content — this happens on "
                                + "the Google Drive mount. Re-run writing to local disk and copy the "
                                + "result in, then verify the size. Do not report numbers from this run.");
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
