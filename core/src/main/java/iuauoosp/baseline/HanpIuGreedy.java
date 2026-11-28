// SPDX-License-Identifier: MIT
package iuauoosp.baseline;

import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.MinerConfig;
import iuauoosp.miner.TopKHeap;
import iuauoosp.model.QDatabase;

/**
 * The constructed strongest baseline: the non-overlapping average-utility
 * framework extended to accept internal utility, but still selecting
 * occurrences with earliest-finish greedy.
 *
 * <p>Why it exists. The published non-overlapping miners carry no internal
 * utility at all, so beating them would only show that a richer model differs
 * from a poorer one. This configuration holds the model fixed and varies
 * exactly one thing — the occurrence-selection rule — which is the only
 * comparison that isolates the dynamic program.
 *
 * <p>It shares the whole codebase with the proposed method and differs by one
 * enum value. Because it changes the produced top-k set it is a competing
 * method, reported in {@code tab_method_comparison} and
 * {@code tab_baseline_nonoverlap}, never in {@code tab_ablation}.
 */
public final class HanpIuGreedy {

    private HanpIuGreedy() {
    }

    public static MinerConfig configFrom(MinerConfig reference) {
        MinerConfig c = reference.copy();
        c.selector = MinerConfig.SelectorKind.GREEDY_EARLIEST_FINISH;
        return c;
    }

    public static TopKHeap run(QDatabase db, MinerConfig reference, Counters counters, PhaseTimer timer) {
        return new IuooMiner(db, configFrom(reference), counters, timer).mine();
    }
}
