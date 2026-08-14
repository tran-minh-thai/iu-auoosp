package iuaunosp.instrument;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Identity of one experimental run.
 *
 * <p>Every table, figure and intermediate file carries the {@code run_id} in
 * its header, and every run-describing parameter that appears in a table is
 * read back from {@code run_meta.json} rather than typed into a plotting
 * script. Hand-typed table parameters drift: a threshold printed ten times
 * larger than the one actually used contradicts the very results it labels.
 */
public final class RunMetadata {

    private final String runId;
    private final String scenario;
    private final Map<String, Object> environment = new LinkedHashMap<>();

    private RunMetadata(String runId, String scenario) {
        this.runId = runId;
        this.scenario = scenario;
    }

    /**
     * Identifiers are stamped to the millisecond, not the second. At second
     * granularity two runs launched back to back share a directory and the
     * second one silently replaces the first: four runs of an A/B comparison
     * once produced two result files, and nothing in the output said so. A
     * collision now cannot happen quietly, and {@link #writeTo} refuses to enter
     * a directory that already holds a run.
     */
    public static RunMetadata create(String scenario, String label) {
        String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").format(ZonedDateTime.now());
        String runId = scenario + "_" + stamp + (label == null || label.isBlank() ? "" : "_" + label);
        RunMetadata meta = new RunMetadata(runId, scenario);
        Runtime rt = Runtime.getRuntime();
        meta.environment.put("java_vendor", System.getProperty("java.vendor"));
        meta.environment.put("java_version", System.getProperty("java.version"));
        meta.environment.put("jvm_args", ManagementBridge.jvmArguments());
        meta.environment.put("os_name", System.getProperty("os.name"));
        meta.environment.put("os_version", System.getProperty("os.version"));
        meta.environment.put("os_arch", System.getProperty("os.arch"));
        meta.environment.put("available_processors", rt.availableProcessors());
        meta.environment.put("max_heap_bytes", rt.maxMemory());
        // The warm-up procedure has to be described by its numbers rather than by
        // the word "warm-up": which collector ran and whether JIT tiering was on
        // change the shape of the timings, and neither is recoverable afterwards.
        meta.environment.put("gc_collectors", ManagementBridge.garbageCollectors());
        meta.environment.put("jit_tiered_compilation", ManagementBridge.tieredCompilation());
        meta.environment.put("started_at", ZonedDateTime.now().toString());
        meta.environment.put("git_commit", GitBridge.headCommitOrUnknown());
        // What actually distinguishes two runs of the same scenario is none of the
        // above: it is the command line, the bytes of the dataset and the bytes of
        // the compiled code. Without them a second an earlier scenario run at a different
        // --gap-max is indistinguishable from the first, so nobody can tell
        // whether a question has already been answered, and the cheap failure is
        // running it again. run_scenario.sh computes these and passes them down;
        // when a runner is invoked directly they are simply absent rather than
        // wrong.
        for (String key : new String[] {"cmdline", "dataset_sha256", "code_sha256", "run_key"}) {
            String value = System.getProperty("iuno." + key);
            if (value != null && !value.isBlank()) {
                meta.environment.put(key, value);
            }
        }
        return meta;
    }

    public String runId() {
        return runId;
    }

    public String scenario() {
        return scenario;
    }

    public void put(String key, Object value) {
        environment.put(key, value);
    }

    public Map<String, Object> asMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("run_id", runId);
        map.put("scenario", scenario);
        map.putAll(environment);
        return map;
    }

    /** Writes {@code run_meta.json} next to the raw result files of this run. */
    public void writeTo(Path runDirectory) {
        try {
            Path existing = runDirectory.resolve("run_meta.json");
            if (Files.exists(existing)) {
                throw new IllegalStateException(
                        "A run already exists at " + runDirectory + ". Writing into it would "
                                + "replace results that nothing else records. Two runs must never "
                                + "share an identifier.");
            }
            Files.createDirectories(runDirectory);
            StringBuilder sb = new StringBuilder("{\n");
            Map<String, Object> map = asMap();
            int i = 0;
            for (Map.Entry<String, Object> e : map.entrySet()) {
                sb.append("  \"").append(e.getKey()).append("\": ");
                Object v = e.getValue();
                if (v instanceof Number || v instanceof Boolean) {
                    sb.append(v);
                } else {
                    sb.append('"').append(String.valueOf(v).replace("\"", "\\\"")).append('"');
                }
                sb.append(++i == map.size() ? "\n" : ",\n");
            }
            sb.append("}\n");
            Files.writeString(runDirectory.resolve("run_meta.json"), sb.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final class ManagementBridge {
        static String jvmArguments() {
            return String.join(" ", java.lang.management.ManagementFactory
                    .getRuntimeMXBean().getInputArguments());
        }

        static String garbageCollectors() {
            StringBuilder sb = new StringBuilder();
            for (java.lang.management.GarbageCollectorMXBean bean
                    : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(bean.getName());
            }
            return sb.toString();
        }

        /**
         * Read from the live VM rather than parsed out of the command line: the
         * flag is usually absent and the answer is then the platform default,
         * which is exactly the case a command-line scan would get wrong.
         */
        static String tieredCompilation() {
            try {
                Class<?> diagnostic = Class.forName("com.sun.management.HotSpotDiagnosticMXBean");
                Object bean = java.lang.management.ManagementFactory.getPlatformMXBean(
                        diagnostic.asSubclass(java.lang.management.PlatformManagedObject.class));
                Object option = diagnostic.getMethod("getVMOption", String.class)
                        .invoke(bean, "TieredCompilation");
                return String.valueOf(option.getClass().getMethod("getValue").invoke(option));
            } catch (Exception e) {
                return "unknown";
            }
        }
    }

    private static final class GitBridge {
        static String headCommitOrUnknown() {
            try {
                Process p = new ProcessBuilder("git", "rev-parse", "HEAD")
                        .redirectErrorStream(true).start();
                String out = new String(p.getInputStream().readAllBytes()).trim();
                return p.waitFor() == 0 ? out : "unknown";
            } catch (Exception e) {
                return "unknown";
            }
        }
    }
}
