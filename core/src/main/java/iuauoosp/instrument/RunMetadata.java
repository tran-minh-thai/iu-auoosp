// SPDX-License-Identifier: MIT
package iuauoosp.instrument;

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
    /** The machine's name, or {@code "unknown"} when nothing on the host says. */
    private static String hostname() {
        for (String key : new String[] {"COMPUTERNAME", "HOSTNAME", "HOST"}) {
            String value = System.getenv(key);
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        try {
            String value = java.net.InetAddress.getLocalHost().getHostName();
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        } catch (java.net.UnknownHostException ignored) {
            // A host with no resolvable name is not an error worth stopping a
            // measurement for; it is a fact worth recording as "unknown".
        }
        return "unknown";
    }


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
        // Which machine wrote this. Not one of 1523 artifacts recorded it, so the
        // only thing separating a development run from a measurement run was the
        // directory it happened to be filed under -- and a directory is a naming
        // convention, not a fact carried by the file. Timings are the one number
        // that genuinely depends on the machine, so the machine belongs beside
        // them. Environment first because a runner may be launched by hand, then
        // the host name; unknown rather than a guess if neither answers.
        meta.environment.put("hostname", hostname());
        meta.environment.put("available_processors", rt.availableProcessors());
        meta.environment.put("max_heap_bytes", rt.maxMemory());
        // The warm-up procedure has to be described by its numbers rather than by
        // the word "warm-up": which collector ran and whether JIT tiering was on
        // change the shape of the timings, and neither is recoverable afterwards.
        meta.environment.put("gc_collectors", ManagementBridge.garbageCollectors());
        meta.environment.put("jit_tiered_compilation", ManagementBridge.tieredCompilation());
        meta.environment.put("started_at", ZonedDateTime.now().toString());
        meta.environment.put("git_commit", GitBridge.headCommitOrUnknown());
        meta.environment.put("git_tree", GitBridge.treeState());
        // What actually distinguishes two runs of the same scenario is none of the
        // above: it is the command line, the bytes of the dataset and the bytes of
        // the compiled code. Without them a second an earlier scenario run at a different
        // --gap-max is indistinguishable from the first, so nobody can tell
        // whether a question has already been answered, and the cheap failure is
        // running it again. run_scenario.sh computes these and passes them down;
        // when a runner is invoked directly they are simply absent rather than
        // wrong.
        // source_check says whether the language gate passed, was skipped, or never
            // ran for this invocation. It is recorded because a bypass that leaves no
            // trace in the artifact is a bypass nobody can audit: an override appended
            // to the gate script disabled it entirely, and not one artifact said so.
            for (String key : new String[] {"cmdline", "dataset_sha256", "code_sha256",
                                            "run_key", "source_check"}) {
            String value = System.getProperty("iuoo." + key);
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

    /**
     * Records a field, and keeps the file on disk in step with it.
     *
     * <p>Callers naturally write the metadata early, so that a run which dies
     * halfway still leaves a record of what it was, and then learn things later
     * that belong in that record. Before this, anything added after the write was
     * kept in memory and silently dropped. The ablation runner did exactly that
     * with {@code arms_measured} and {@code arms_skipped}, so a run that measured
     * 12 of 14 arms produced an artifact that did not say which two were missing
     * — a narrowed ablation indistinguishable from a complete one, which is the
     * worst possible shape for that particular omission.
     */
    public void put(String key, Object value) {
        environment.put(key, value);
        if (written != null) {
            writeFile(written);
        }
    }

    public Map<String, Object> asMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("run_id", runId);
        map.put("scenario", scenario);
        map.putAll(environment);
        return map;
    }

    /** Where the file was written, so later fields can be flushed to the same place. */
    private Path written;

    /** Writes {@code run_meta.json} next to the raw result files of this run. */
    public void writeTo(Path runDirectory) {
        Path existing = runDirectory.resolve("run_meta.json");
        if (Files.exists(existing)) {
            throw new IllegalStateException(
                    "A run already exists at " + runDirectory + ". Writing into it would "
                            + "replace results that nothing else records. Two runs must never "
                            + "share an identifier.");
        }
        writeFile(runDirectory);
        written = runDirectory;
    }

    private void writeFile(Path runDirectory) {
        try {
            Files.createDirectories(runDirectory);
            StringBuilder sb = new StringBuilder("{\n");
            Map<String, Object> map = asMap();
            int i = 0;
            int[] replaced = {0};
            Map<String, Object> scrubbed = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : map.entrySet()) {
                Object v = e.getValue();
                scrubbed.put(e.getKey(), v instanceof Number || v instanceof Boolean || v == null
                        ? v : portableText(String.valueOf(v), replaced));
            }
            scrubbed.put("path_placeholders", replaced[0]);
            map = scrubbed;
            for (Map.Entry<String, Object> e : map.entrySet()) {
                sb.append("  \"").append(jsonEscape(e.getKey())).append("\": ");
                Object v = e.getValue();
                if (v instanceof Number || v instanceof Boolean) {
                    sb.append(v);
                } else {
                    sb.append('"').append(jsonEscape(String.valueOf(v))).append('"');
                }
                sb.append(++i == map.size() ? "\n" : ",\n");
            }
            sb.append("}\n");
            Files.writeString(runDirectory.resolve("run_meta.json"), sb.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * A path as it may appear in an artifact or a log: the repository root is
     * written {@code <repo>} and the user's home directory {@code <home>}.
     *
     * <p>Every runner recorded its input files with {@code toAbsolutePath()}, so
     * each {@code run_meta.json} carried the home directory of the machine that
     * wrote it, the development machine and the Windows measurement
     * machine alike, and a public repository
     * would have published both. The relative part is kept: it is what tells a
     * reader which file was read.
     */
    public static String portable(Path path) {
        return portableText(path.toAbsolutePath().toString(), new int[1]);
    }

    /** {@link #portable(Path)} applied to free text; {@code count[0]} grows by one per replacement. */
    static String portableText(String text, int[] count) {
        String out = text;
        Path repository = GitBridge.repositoryRoot();
        if (repository != null) {
            out = replaceCounted(out, repository.toAbsolutePath().normalize().toString(), "<repo>", count);
        }
        String home = System.getProperty("user.home");
        if (home != null && home.length() > 1) {
            out = replaceCounted(out, Path.of(home).toAbsolutePath().normalize().toString(), "<home>", count);
        }
        return out;
    }

    private static String replaceCounted(String text, String prefix, String placeholder, int[] count) {
        // Both separators: a Windows path may be written with either.
        for (String form : new String[] {prefix, prefix.replace('\\', '/')}) {
            int at;
            while ((at = text.indexOf(form)) >= 0) {
                text = text.substring(0, at) + placeholder + text.substring(at + form.length());
                count[0]++;
            }
        }
        return text;
    }

    /**
     * Escapes a value for JSON. The backslash must be handled first, and it is
     * the character that broke this file in practice: a suite run on Windows
     * wrote a Windows path (drive letter, backslashes) verbatim into every {@code run_meta.json},
     * and 34 of 38 files were unparseable as a result. The previous version
     * escaped the double quote only, which is correct on POSIX paths and silently
     * wrong everywhere else — the provenance survived only because a human could
     * still read it.
     */
    static String jsonEscape(String raw) {
        StringBuilder out = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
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

    /**
     * Commit and working-tree state of the code that is running.
     *
     * <p>Two things were wrong before and both showed up on a real suite. First,
     * git was invoked in the JVM's working directory rather than where the code
     * lives, so the answer depended on where the operator happened to stand.
     * Second, and worse, a failure and an absence were both reported as
     * {@code "unknown"}. Those are different facts: "git refused to answer" is a
     * tooling problem, while "this code was not run from a checkout at all" is a
     * statement about reproducibility, and it is the one that actually occurred —
     * the experiment machine ran from an unpacked archive, so there was no
     * repository to ask. A reader of the old artifacts could not tell which had
     * happened. They are now separate values.
     *
     * <p>The tree state is recorded beside the commit because a hash taken from a
     * dirty tree describes code that never ran. That is worse than recording
     * nothing: with nothing, a reader asks; with a wrong hash, they stop asking.
     */
    private static final class GitBridge {

        static String headCommitOrUnknown() {
            Path repository = repositoryRoot();
            if (repository == null) {
                return "no-git-repository";
            }
            String head = git(repository, "rev-parse", "HEAD");
            return head == null ? "git-unavailable" : head;
        }

        /** How many changed paths to name before switching to a count. */
        private static final int NAMED_FILE_LIMIT = 6;

        /**
         * {@code clean}, {@code MODIFIED (...)}, or a reason. Made visible in the
         * artifact rather than only checked at a gate, so that a run started from
         * a dirty tree stays legible after the fact.
         *
         * <p>The changed paths are named, not merely counted. A bare count says
         * only that something differed from the commit the artifact also records,
         * which leaves the reader unable to tell an edit to a run script from an
         * edit to the measured algorithm -- and unable to tell two runs apart when
         * both say the same number.
         *
         * <p>The fingerprint covers the porcelain status and the diff against
         * HEAD, so two dirty trees that differ produce different values. It does
         * NOT cover the contents of untracked files: those appear in the status by
         * name only, so an untracked file edited between two runs leaves the
         * fingerprint unchanged. Anything that must be reproducible belongs in a
         * commit, which is what the clean state exists to record.
         */
        static String treeState() {
            Path repository = repositoryRoot();
            if (repository == null) {
                return "no-git-repository";
            }
            String status = git(repository, "status", "--porcelain");
            if (status == null) {
                return "git-unavailable";
            }
            if (status.isBlank()) {
                return "clean";
            }
            java.util.List<String> names = status.lines()
                    .filter(line -> !line.isBlank())
                    // Strip the status field by SHAPE, not by a fixed offset. The
                    // helper that runs git trims the whole output, which removes the
                    // leading space of the first porcelain line and only that one, so
                    // a substring(3) here silently ate the first character of exactly
                    // one path -- and the artifact still looked well formed.
                    .map(line -> line.replaceFirst("^\\s*\\S{1,2}\\s+", ""))
                    .sorted()
                    .toList();
            String shown = names.size() <= NAMED_FILE_LIMIT
                    ? String.join(", ", names)
                    : String.join(", ", names.subList(0, NAMED_FILE_LIMIT))
                            + ", and " + (names.size() - NAMED_FILE_LIMIT) + " more";
            String diff = git(repository, "diff", "HEAD");
            String fingerprint = shortDigest(status + (diff == null ? "" : diff));
            return "MODIFIED (" + names.size() + " files: " + shown
                    + "; fingerprint " + fingerprint + ")";
        }

        /** First sixteen hex characters of the SHA-256 of the given text. */
        private static String shortDigest(String text) {
            try {
                byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                StringBuilder out = new StringBuilder();
                for (int i = 0; i < 8; i++) {
                    out.append(String.format("%02x", hash[i]));
                }
                return out.toString();
            } catch (java.security.NoSuchAlgorithmException impossible) {
                return "digest-unavailable";
            }
        }

        /**
         * Walks up from the location of this class, not from the working
         * directory. Where the operator stood when they typed the command is not
         * a property of the code that ran.
         */
        static Path repositoryRoot() {
            try {
                Path here = Path.of(RunMetadata.class.getProtectionDomain()
                        .getCodeSource().getLocation().toURI());
                for (Path p = Files.isDirectory(here) ? here : here.getParent();
                     p != null; p = p.getParent()) {
                    if (Files.exists(p.resolve(".git"))) {
                        return p;
                    }
                }
            } catch (Exception ignored) {
                // Fall through: treated as "no repository", which is the honest
                // reading — we could not locate one.
            }
            return null;
        }

        private static String git(Path repository, String... arguments) {
            try {
                java.util.List<String> command = new java.util.ArrayList<>();
                command.add("git");
                command.add("-C");
                command.add(repository.toString());
                command.addAll(java.util.Arrays.asList(arguments));
                Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
                String out = new String(p.getInputStream().readAllBytes()).trim();
                return p.waitFor() == 0 ? out : null;
            } catch (Exception e) {
                return null;
            }
        }
    }
}
