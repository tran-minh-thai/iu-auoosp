// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.cli.RunTraversalBaseline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * When the traversal-baseline runner may write a time or a memory figure.
 *
 * <p>The rule is that a probe or invariant tree never receives one, whatever the
 * session declares, and that an unmarked directory receives one only on a declared
 * measurement machine. Each branch is checked, including the one where the
 * declaration is present and must still be ignored.
 */
class TraversalBaselineTimingModeTest {

    @TempDir
    Path root;

    private Path tree(String role) throws Exception {
        Path dir = Files.createDirectories(root.resolve(role));
        Files.writeString(dir.resolve(".artifact-tree"), "role: " + role + "\n");
        return Files.createDirectories(dir.resolve("some-run"));
    }

    @Test
    void theNearestMarkerDecidesTheRole() throws Exception {
        assertEquals("probe", RunTraversalBaseline.treeRole(tree("probe")));
        assertEquals("measurement", RunTraversalBaseline.treeRole(tree("measurement")));
        assertEquals("unmarked", RunTraversalBaseline.treeRole(Files.createDirectories(root.resolve("x/y"))));
    }

    @Test
    void timesAreWrittenOnlyWhereTheyMayBeQuoted() {
        assertTrue(RunTraversalBaseline.recordsTiming("measurement", false));
        assertTrue(RunTraversalBaseline.recordsTiming("measurement", true));
        assertTrue(RunTraversalBaseline.recordsTiming("unmarked", true));
        assertFalse(RunTraversalBaseline.recordsTiming("unmarked", false));
        assertFalse(RunTraversalBaseline.recordsTiming("probe", true));
        assertFalse(RunTraversalBaseline.recordsTiming("invariant", true));
        assertFalse(RunTraversalBaseline.recordsTiming("probe", false));
    }
}
