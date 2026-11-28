// SPDX-License-Identifier: MIT
package iuauoosp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import iuauoosp.instrument.RunMetadata;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * An artifact must not carry the home directory of the machine that wrote it.
 *
 * <p>Every runner recorded its input files with {@code toAbsolutePath()}, so 227
 * files of the repository carried the writer's home directory.
 */
class RunMetadataPortablePathTest {

    private static final String HOME = Path.of(System.getProperty("user.home")).toAbsolutePath().toString();

    @Test
    void aPathUnderTheHomeDirectoryIsWrittenWithAPlaceholder() {
        String written = RunMetadata.portable(Path.of(HOME, "data", "x.seq"));
        assertFalse(written.contains(HOME), written);
        assertTrue(written.startsWith("<home>") || written.startsWith("<repo>"), written);
        assertTrue(written.endsWith("x.seq"), written);
    }

    @Test
    void aPathInsideTheRepositoryKeepsItsRelativePart() {
        String written = RunMetadata.portable(Path.of("src", "main", "java").toAbsolutePath());
        assertTrue(written.startsWith("<repo>"), written);
        assertTrue(written.replace('\\', '/').endsWith("core/src/main/java"), written);
    }

    @Test
    void aPathOutsideHomeAndRepositoryIsUnchanged() {
        Path outside = Path.of("/opt/somewhere/file.txt");
        assertEquals(outside.toAbsolutePath().toString(), RunMetadata.portable(outside));
    }

    @Test
    void runMetaJsonCarriesNoHomeDirectoryAndCountsTheReplacements(@TempDir Path directory) throws Exception {
        RunMetadata meta = RunMetadata.create("portable-path-test", null);
        meta.put("sequence_file", Path.of(HOME, "data", "a.seq").toString());
        meta.put("utility_file", Path.of(HOME, "data", "a.util").toString());
        meta.writeTo(directory);
        String json = Files.readString(directory.resolve("run_meta.json"));
        String escapedHome = HOME.replace("\\", "\\\\");
        assertFalse(json.contains(HOME) || json.contains(escapedHome), json);
        assertTrue(json.contains("\"path_placeholders\": "), json);
        int count = Integer.parseInt(json.replaceAll("(?s).*\"path_placeholders\": (\\d+).*", "$1"));
        assertTrue(count >= 2, "at least the two file paths were replaced, found " + count);
    }
}
