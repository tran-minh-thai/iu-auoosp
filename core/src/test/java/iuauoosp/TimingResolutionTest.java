// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.instrument.TimingProtocol;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The separation test must refuse to answer below the harness's resolution.
 *
 * <p>Pinned because the failure it guards against already happened: a 2% difference
 * with a tiny within-run standard deviation was reported as "separated beyond
 * noise", and two optimisations were rejected on readings of that kind. A test that
 * only checked the arithmetic of two standard errors would have passed then too.
 */
class TimingResolutionTest {

    @Test
    void aDifferenceBelowTheFloorIsUnresolvableNoMatterHowSmallTheStandardDeviation() {
        var fast = TimingProtocol.Measured.ofExternalTimings("a", timings(1000.0, 5), 2);
        var slow = TimingProtocol.Measured.ofExternalTimings("b", timings(1020.0, 5), 2);

        assertEquals(TimingProtocol.Separation.BELOW_RESOLUTION, fast.separationFrom(slow),
                "a 2% difference is inside the between-invocation spread of this harness, "
                        + "so no per-cell claim may be made however small the within-run sd is");
        assertTrue(!fast.separatedFrom(slow),
                "the boolean form must inherit the floor, or callers keep reading the old answer");
    }

    @Test
    void aLargeDifferenceStillSeparates() {
        var fast = TimingProtocol.Measured.ofExternalTimings("a", timings(1000.0, 5), 2);
        var slow = TimingProtocol.Measured.ofExternalTimings("b", timings(3000.0, 5), 2);

        assertEquals(TimingProtocol.Separation.SEPARATED, fast.separationFrom(slow));
    }

    /** The sign test is the instrument below the floor, so its arithmetic is pinned too. */
    @Test
    void signTestMatchesTheDecisionsTakenOnIt() {
        assertTrue(TimingProtocol.signTestPValue(30, 36) < 0.001,
                "30 of 36 one way is why the feasibility test was switched on");
        assertTrue(TimingProtocol.signTestPValue(33, 36) < 0.001,
                "33 of 36 is why threshold raising was switched off");
        assertTrue(TimingProtocol.signTestPValue(23, 36) > 0.05,
                "23 of 36 is why parent links were not switched on");
        assertEquals(1.0, TimingProtocol.signTestPValue(18, 36), 1e-9,
                "an even split must give no evidence at all");
    }

    private static double[] timings(double value, int count) {
        double[] out = new double[count];
        for (int i = 0; i < count; i++) {
            // A deliberately tiny spread: the point is that the floor, not the
            // standard error, is what stops the claim.
            out[i] = value + (i % 2 == 0 ? 0.1 : -0.1);
        }
        return out;
    }
}
