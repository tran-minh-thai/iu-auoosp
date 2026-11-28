// SPDX-License-Identifier: MIT
package iuauoosp.index;

import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One-pass index mapping (item, sequence) to the ascending list of positions
 * carrying that item, together with the internal utility at each position.
 *
 * <p>This is the {@code --posdict} arm of the ablation. Its counterpart is a
 * rescan of the sequence, implemented in {@link #rescan}. Both arms must return
 * identical position lists; the ablation is only legitimate because of that.
 *
 * <p><b>Sparse by (item, sequence), not dense.</b> The first version gave every
 * item a slot for every sequence, which is fine on a four-letter alphabet and
 * fatal on a real one: sixteen thousand items across two hundred thousand
 * sequences is close to four billion slots, and it exhausted memory before
 * mining started. Real sequence databases are extremely sparse in that product —
 * a session touches a handful of the catalogue — so the index is keyed by the
 * pair that actually occurs.
 */
public final class PositionDictionary {

    /** Keyed by item and sequence packed into one long; only pairs that occur are present. */
    private final Map<Long, int[]> positionsByItemAndSequence = new HashMap<>();
    /** Item to the ascending sequence identifiers that contain it. */
    private final Map<Integer, int[]> sequencesByItem = new HashMap<>();
    private final QDatabase db;
    private long entryCount;

    private PositionDictionary(QDatabase db) {
        this.db = db;
    }

    public static PositionDictionary build(QDatabase db) {
        PositionDictionary dict = new PositionDictionary(db);
        Map<Integer, List<Integer>> sequenceLists = new HashMap<>();
        for (QSequence s : db.sequences()) {
            Map<Integer, List<Integer>> perItem = new HashMap<>();
            for (int p = 0; p < s.length(); p++) {
                perItem.computeIfAbsent(s.itemAt(p), k -> new ArrayList<>()).add(p);
            }
            for (Map.Entry<Integer, List<Integer>> e : perItem.entrySet()) {
                int[] arr = new int[e.getValue().size()];
                for (int i = 0; i < arr.length; i++) {
                    arr[i] = e.getValue().get(i);
                }
                dict.positionsByItemAndSequence.put(key(e.getKey(), s.sequenceId()), arr);
                dict.entryCount += arr.length;
                sequenceLists.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(s.sequenceId());
            }
        }
        for (Map.Entry<Integer, List<Integer>> e : sequenceLists.entrySet()) {
            int[] ids = new int[e.getValue().size()];
            for (int i = 0; i < ids.length; i++) {
                ids[i] = e.getValue().get(i);
            }
            dict.sequencesByItem.put(e.getKey(), ids);
        }
        return dict;
    }

    private static long key(int item, int sequenceId) {
        return ((long) item << 32) | (sequenceId & 0xffffffffL);
    }


    private static final int[] EMPTY = new int[0];

    /** Ascending positions of {@code item} inside sequence {@code sequenceId}. */
    public int[] positions(int item, int sequenceId) {
        return positionsByItemAndSequence.getOrDefault(key(item, sequenceId), EMPTY);
    }

    /**
     * Sequences that contain the item at all, ascending. Seeding a length-one
     * carrier by scanning every sequence for every item is quadratic in the wrong
     * quantity; this turns it into a lookup.
     */
    public int[] sequencesContaining(int item) {
        return sequencesByItem.getOrDefault(item, EMPTY);
    }

    /** Ablation counterpart: same answer, obtained by scanning the sequence. */
    public static int[] rescan(QSequence s, int item) {
        int count = 0;
        for (int p = 0; p < s.length(); p++) {
            if (s.itemAt(p) == item) {
                count++;
            }
        }
        int[] out = new int[count];
        int k = 0;
        for (int p = 0; p < s.length(); p++) {
            if (s.itemAt(p) == item) {
                out[k++] = p;
            }
        }
        return out;
    }

    /**
     * Measured size in stored position entries, reported per dataset in
     * {@code tab_worst_case_memory}. An asymptotic statement is not a
     * substitute for this number.
     */
    public long entryCount() {
        return entryCount;
    }

    public QDatabase database() {
        return db;
    }
}
