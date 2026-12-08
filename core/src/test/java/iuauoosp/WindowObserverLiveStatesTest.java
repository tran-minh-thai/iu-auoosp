// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.model.Occurrence;
import iuauoosp.select.SelectionResult;
import iuauoosp.select.WmnosWindowDP;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The live-state count the window program reports, on an instance whose table is worked by hand. */
class WindowObserverLiveStatesTest {

    @Test
    void reportsTheReachableStatesOfEachWindow() {
        // Occurrences (1,2) and (2,3) share position 2. Span maximum 3.
        // End 2: tracked {1,2}, states 00 (nothing) and 11 (took (1,2)) are reachable: 2 live of 4.
        // End 3: tracked {1,2,3}; nothing -> 000, (1,2) kept -> 011, (2,3) alone -> 110; (2,3) after
        // (1,2) conflicts on position 2. 3 live of 8.
        List<Occurrence> occurrences = List.of(
                new Occurrence(new int[] {1, 2}, 5.0),
                new Occurrence(new int[] {2, 3}, 7.0));
        List<int[]> windows = new ArrayList<>();
        List<long[]> live = new ArrayList<>();
        WmnosWindowDP dp = new WmnosWindowDP(3, 24, false).observingWindows(new WmnosWindowDP.WindowObserver() {
            @Override
            public void onWindow(int trackedPositions, int occurrencesEndingHere) {
                windows.add(new int[] {trackedPositions, occurrencesEndingHere});
            }

            @Override
            public void onLiveStates(int trackedPositions, long liveStates) {
                live.add(new long[] {trackedPositions, liveStates});
            }
        });
        SelectionResult result = dp.select(occurrences, false);
        assertEquals(7.0, result.totalUtility(), 1e-12);
        assertEquals(2, windows.size());
        assertEquals(2, windows.get(0)[0]);
        assertEquals(3, windows.get(1)[0]);
        assertEquals(2, live.size());
        assertEquals(2L, live.get(0)[1]);
        assertEquals(3L, live.get(1)[1]);
    }
}
