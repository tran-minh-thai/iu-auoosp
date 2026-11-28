// SPDX-License-Identifier: MIT
package iuauoosp.baseline;

import iuauoosp.model.Constraints;
import iuauoosp.model.QDatabase;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared behaviour of the Python implementations in the Nettree line, published
 * by their authors at {@code wuc567/Pattern-Mining}.
 *
 * <p>They have the same shape, verified on 2026-08-07: an entry point
 * {@code F(filename, mingap, maxgap, minsup, output_filename)} whose parameters
 * are set in {@code __main__} rather than read from the command line, an input of
 * one bare character sequence per line, and a common {@code output} routine that
 * lists patterns level by level and then prints a statistics block.
 *
 * <p>Because the parameters are not command-line arguments, a driver is generated
 * that imports the module and calls it. The upstream tree is read and never
 * written: it carries no licence, and a harness that edits its inputs in place
 * also destroys the checksum manifest that pins what a published run consumed.
 *
 * <p>None of these implementations has a span constraint. Running one at a finite
 * maxSpan would compare a constrained method against an unconstrained one, so the
 * adapter refuses rather than dropping the constraint from one side in silence.
 *
 * <p>They do take a real {@code maxgap} whose value drives their cost, and they
 * cannot represent an unbounded one. Handing them
 * {@link Constraints#unconstrained()} makes NOSEP fail inside its gap handling
 * and makes HANP-Miner run without finishing, both discovered by trying it. The
 * adapter therefore requires a finite gap bound and says why.
 */
public abstract class NettreePythonAdapter implements ExternalBaseline {

    private static final Pattern PATTERN_COUNT =
            Pattern.compile("The number of frequent patterns:\\s*(\\d+)");
    private static final Pattern TIME_SECONDS =
            Pattern.compile("The time-consuming:\\s*([0-9.eE+-]+)\\s*s");
    private static final Pattern MEMORY_MB =
            Pattern.compile("Memory usage of the current process:\\s*([0-9.]+)\\s*MB");

    /**
     * Largest gap bound these implementations can be handed. Chosen well below
     * anything a sequence could need, so that an accidental sentinel is caught
     * rather than turned into a run that never ends.
     */
    public static final int MAX_REPRESENTABLE_GAP = 10_000;

    protected final Path moduleDirectory;
    protected final String datasetName;
    protected final Constraints constraints;

    protected NettreePythonAdapter(Path moduleDirectory, String datasetName,
                                   Constraints constraints) {
        this.moduleDirectory = moduleDirectory;
        this.datasetName = datasetName;
        this.constraints = constraints;
    }

    /** File name of the published module, for instance {@code NOSEP.py}. */
    protected abstract String moduleFileName();

    /** Name of the entry-point function inside that module. */
    protected abstract String entryPointName();

    /**
     * Module-level names the driver must set before calling the entry point,
     * replicating what the module's own {@code __main__} block does.
     *
     * <p>Empty for a module whose entry point passes everything it needs. NOSEP
     * overrides it because its {@code deal_range} reads {@code mingap} and
     * {@code maxgap} from module scope while {@code NOSEP(...)} receives them as
     * local parameters and never publishes them. The script works when run as a
     * script only because {@code __main__} happens to bind those names first;
     * imported and called directly, as its own signature invites, it fails.
     * Setting them here supplies the parameters the way the script's own entry
     * point does, and changes no algorithm.
     */
    protected java.util.Map<String, String> moduleGlobals() {
        return java.util.Map.of();
    }

    /**
     * Gives a subclass the chance to rewrite the module before it runs. The
     * default returns the upstream file untouched; HANP-Miner overrides it
     * because its utility table and its pruning constant are literals.
     */
    protected Path prepareModule(Path workingDirectory) throws IOException {
        return moduleDirectory.resolve(moduleFileName());
    }

    @Override
    public Path prepareInput(QDatabase db, Path workingDirectory) throws IOException {
        return BaselineFormats.writeNettreeCharacters(db, workingDirectory, datasetName);
    }

    @Override
    public List<String> command(Path interpreter, Path inputFile, double threshold) {
        if (constraints.gapMax() > MAX_REPRESENTABLE_GAP) {
            throw new IllegalStateException(
                    name() + " takes maxgap as a real parameter and its cost grows with it; it "
                            + "cannot be given the unbounded value " + constraints.gapMax()
                            + ". NOSEP fails inside its gap handling and HANP-Miner does not "
                            + "finish. Choose the finite gap bound the comparison actually uses.");
        }
        if (constraints.spanMax() < Integer.MAX_VALUE - 1) {
            throw new IllegalStateException(
                    name() + " has no span constraint, so it cannot be run at maxSpan="
                            + constraints.spanMax() + ". Compare at an unconstrained span or "
                            + "report the difference; do not drop the constraint from one side "
                            + "of the comparison in silence.");
        }
        Path directory = inputFile.getParent();
        try {
            Path module = prepareModule(directory);
            Path driver = directory.resolve("run_" + name().toLowerCase() + ".py");
            Files.writeString(driver, driverSource(module, inputFile, threshold, directory));
            return List.of(interpreter.toString(), driver.toAbsolutePath().toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String driverSource(Path module, Path inputFile, double threshold, Path directory) {
        StringBuilder globals = new StringBuilder();
        for (java.util.Map.Entry<String, String> entry : moduleGlobals().entrySet()) {
            globals.append("module.").append(entry.getKey())
                   .append(" = ").append(entry.getValue()).append('\n');
        }
        return """
                import sys, importlib.util
                spec = importlib.util.spec_from_file_location("baseline_module", %s)
                module = importlib.util.module_from_spec(spec)
                sys.modules["baseline_module"] = module
                spec.loader.exec_module(module)
                %smodule.%s(%s, %d, %d, %s, %s)
                """.formatted(
                quote(module.toAbsolutePath().toString()),
                globals.toString(),
                entryPointName(),
                quote(inputFile.toAbsolutePath().toString()),
                constraints.gapMin(),
                constraints.gapMax(),
                Double.toString(threshold),
                quote(resultFile(directory).toAbsolutePath().toString()));
    }

    protected Path resultFile(Path directory) {
        return directory.resolve(name().toLowerCase() + "_result.txt");
    }

    @Override
    public Result parse(ExternalProcessRunner.Completed completed, Path workingDirectory)
            throws IOException {
        completed.requireSuccess();
        Path resultFile = resultFile(workingDirectory);
        String text = Files.exists(resultFile)
                ? Files.readString(resultFile)
                : completed.stdout();

        Long patternCount = null;
        Matcher countMatcher = PATTERN_COUNT.matcher(text);
        if (countMatcher.find()) {
            patternCount = Long.parseLong(countMatcher.group(1));
        }
        Long millis = null;
        Matcher timeMatcher = TIME_SECONDS.matcher(text);
        if (timeMatcher.find()) {
            millis = Math.round(Double.parseDouble(timeMatcher.group(1)) * 1000);
        }
        Long memoryBytes = null;
        Matcher memoryMatcher = MEMORY_MB.matcher(text);
        if (memoryMatcher.find()) {
            memoryBytes = (long) (Double.parseDouble(memoryMatcher.group(1)) * 1024 * 1024);
        }
        return new Result(patternCount, millis, memoryBytes, parsePatterns(text));
    }

    /**
     * Patterns are listed one level per line before the statistics block, in the
     * character alphabet. Translating them back to item identifiers needs the
     * {@code .itemmap} sidecar written by {@link BaselineFormats}.
     */
    protected static List<String> parsePatterns(String text) {
        List<String> patterns = new ArrayList<>();
        for (String line : text.split("\n")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("-") || trimmed.contains(":")) {
                continue;
            }
            for (String token : trimmed.split("\\s+")) {
                if (!token.isEmpty()) {
                    patterns.add(token);
                }
            }
        }
        return List.copyOf(patterns);
    }

    protected static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
