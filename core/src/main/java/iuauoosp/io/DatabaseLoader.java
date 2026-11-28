// SPDX-License-Identifier: MIT
package iuauoosp.io;

import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Loader for the internal quantitative sequence format.
 *
 * <p>One sequence per line, one token per position, each token
 * {@code item:quantity}. External utilities live in a separate two-column file,
 * {@code item unitProfit}. Keeping the two files apart mirrors the model, where
 * external utility is a property of an item and internal utility a property of a
 * position.
 *
 * <p>The loader performs no reordering, no shuffling and no sampling. Every
 * measure of this problem is defined over positions, so a transformation that
 * touches order changes the problem being measured. Subsetting for the
 * scalability scenario therefore happens by taking whole sequences in file
 * order, implemented in {@link #prefixOfSequences}.
 */
public final class DatabaseLoader {

    private DatabaseLoader() {
    }

    public static QDatabase load(String name, Path sequenceFile, Path utilityFile) throws IOException {
        Map<Integer, Double> external = new HashMap<>();
        for (String line : Files.readAllLines(utilityFile)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String[] parts = trimmed.split("\\s+");
            external.put(Integer.parseInt(parts[0]), Double.parseDouble(parts[1]));
        }

        List<QSequence> sequences = new ArrayList<>();
        int sid = 0;
        for (String line : Files.readAllLines(sequenceFile)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String[] tokens = trimmed.split("\\s+");
            int[] items = new int[tokens.length];
            double[] quantities = new double[tokens.length];
            for (int p = 0; p < tokens.length; p++) {
                int colon = tokens[p].indexOf(':');
                if (colon < 0) {
                    throw new IOException("Malformed token '" + tokens[p] + "' on sequence " + sid
                            + ": expected item:quantity");
                }
                items[p] = Integer.parseInt(tokens[p].substring(0, colon));
                quantities[p] = Double.parseDouble(tokens[p].substring(colon + 1));
            }
            sequences.add(new QSequence(sid++, items, quantities));
        }
        return new QDatabase(name, sequences, external);
    }

    /**
     * Order-preserving subset for the scalability scenario: the first
     * {@code count} sequences, unchanged. Sequence identifiers are reassigned so
     * that the position dictionary stays dense.
     */
    public static QDatabase prefixOfSequences(QDatabase db, int count) {
        List<QSequence> kept = new ArrayList<>(count);
        int sid = 0;
        for (QSequence s : db.sequences()) {
            if (sid >= count) {
                break;
            }
            kept.add(new QSequence(sid++, s.itemsView(), quantitiesOf(s)));
        }
        Map<Integer, Double> external = new HashMap<>();
        for (QSequence s : kept) {
            for (int p = 0; p < s.length(); p++) {
                external.put(s.itemAt(p), db.externalUtility(s.itemAt(p)));
            }
        }
        return new QDatabase(db.name() + "_prefix" + count, kept, external);
    }

    /**
     * External-only view of the database: every internal utility set to one.
     * This is the {@code IUOO-q1} configuration of the internal-utility gate
     * experiment, produced from the same file so that the only difference
     * between the two runs is the quantity vector.
     */
    public static QDatabase withQuantitiesForcedToOne(QDatabase db) {
        List<QSequence> flattened = new ArrayList<>(db.size());
        for (QSequence s : db.sequences()) {
            double[] ones = new double[s.length()];
            java.util.Arrays.fill(ones, 1.0);
            flattened.add(new QSequence(s.sequenceId(), s.itemsView(), ones));
        }
        Map<Integer, Double> external = new HashMap<>();
        for (QSequence s : flattened) {
            for (int p = 0; p < s.length(); p++) {
                external.put(s.itemAt(p), db.externalUtility(s.itemAt(p)));
            }
        }
        return new QDatabase(db.name() + "_q1", flattened, external);
    }

    private static double[] quantitiesOf(QSequence s) {
        double[] q = new double[s.length()];
        for (int p = 0; p < s.length(); p++) {
            q[p] = s.quantityAt(p);
        }
        return q;
    }
}
