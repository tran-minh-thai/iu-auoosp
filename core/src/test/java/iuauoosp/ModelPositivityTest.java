// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The model's positivity assumption, u(x) > 0 and q(t) > 0, enforced where a
 * database is built.
 *
 * <p>The quantity half was already enforced by {@link QSequence}; the external
 * utility half was not, and a table with a zero or negative utility loaded
 * silently. The bounds and the empty-heap threshold of 0.0 are only correct under
 * the assumption, so a violation would change results without any error.
 */
class ModelPositivityTest {

    private static final QSequence SEQUENCE = new QSequence(0, new int[] {1, 2}, new double[] {1.0, 2.0});

    private static QDatabase withUtility(double u) {
        return new QDatabase("t", List.of(SEQUENCE), Map.of(1, u, 2, 1.0));
    }

    @Test
    void positiveExternalUtilityIsAccepted() {
        assertDoesNotThrow(() -> withUtility(0.5));
    }

    @Test
    void zeroNegativeNanAndInfiniteExternalUtilitiesAreRefused() {
        for (double u : new double[] {0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
            IllegalArgumentException e =
                    assertThrows(IllegalArgumentException.class, () -> withUtility(u));
            assertTrue(e.getMessage().contains("item 1"),
                    "the refusal must name the item, got: " + e.getMessage());
        }
    }

    @Test
    void zeroAndNegativeQuantitiesAreRefused() {
        for (double q : new double[] {0.0, -2.0, Double.NaN}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new QSequence(0, new int[] {1}, new double[] {q}));
        }
    }
}
