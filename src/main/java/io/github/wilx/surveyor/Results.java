package io.github.wilx.surveyor;

import static io.github.wilx.surveyor.FilesEx.*;
import static io.github.wilx.surveyor.Plan.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

final class Results {
    enum Status {
        PASS,
        NOT_RUN,
        VALIDATION,
        GENERATION,
        EMPTY,
        INVALID_POM,
        DEPENDENCY,
        COMPILER,
        BUILD,
        TIMEOUT,
        MEMORY,
        INPUT,
        TOOL,
        PROFILE;

        boolean blocked() {
            return switch (this) {
                case INPUT, TOOL, TIMEOUT, MEMORY, DEPENDENCY, PROFILE -> true;
                default -> false;
            };
        }
    }

    record Stage(Status status, int exitCode, long milliseconds, List<String> diagnostics) {
        static Stage error(Status reason, String message) {
            return new Stage(reason, -1, 0, List.of(message));
        }

        boolean ok() {
            return status == Status.PASS;
        }
    }

    static final Stage SKIP = new Stage(Status.NOT_RUN, -1, 0, List.of());

    record Attempt(String mode, Stage generation, Stage compilation) {
        Status outcome() {
            return generation.ok() ? compilation.status : generation.status;
        }

        boolean passed() {
            return outcome() == Status.PASS;
        }
    }

    record Case(
            String id,
            String path,
            String profile,
            String key,
            Inputs.Snapshot inputs,
            Profile settings,
            int timeout,
            List<Attempt> attempts) {
        Attempt first() {
            return attempts.get(0);
        }

        boolean pendingRetry() {
            return attempts.size() == 1
                    && first().mode.equals("default")
                    && first().outcome() == Status.VALIDATION;
        }

        String identity() {
            return path + " [" + profile + "]";
        }
    }

    record Run(
            int schema,
            Build build,
            Map<String, String> artifacts,
            String sourceRevision,
            String catalog,
            String tools,
            String environment,
            String heap,
            Integer maxYamlCodePoints,
            int generators,
            int compilers,
            Map<String, String> profiles,
            Map<String, List<String>> available,
            String generatorVersion) {}

    static boolean hasFile(Path root, String glob) throws IOException {
        if (!Files.isDirectory(root)) return false;
        try (var stream = Files.walk(root)) {
            return stream.anyMatch(
                    f ->
                            Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)
                                    && Inputs.matches(glob, root.relativize(f)));
        }
    }

    private static final Pattern INTERESTING =
            Pattern.compile(
                    "(?i)\\b(warn(?:ing)?s?|errors?|exception|failed|fatal)\\b|\\w+(Exception|Error):|^\\s*(symbol|location|reason|required|found):|^\\s*-\\s+.*(attribute|missing|invalid)");
    private static final Pattern CODES = Pattern.compile("\\x1b\\[[0-9;]*m");

    static Status classify(String log, boolean generating) {
        if (log.contains("OutOfMemoryError") || log.contains("Java heap space"))
            return Status.MEMORY;
        if (generating
                && (log.contains("SpecValidationException")
                        || log.contains("There were issues with the specification. The option")))
            return Status.VALIDATION;
        if (log.contains("Non-parseable POM")
                || log.contains("Malformed POM")
                || log.contains("problems were encountered while processing the POMs"))
            return Status.INVALID_POM;
        if (log.contains("Could not resolve dependencies")
                || log.contains("Could not find artifact")
                || log.contains("Could not transfer artifact")
                || log.contains("has not been downloaded")
                || log.contains("PluginResolutionException")
                || log.contains("DependencyResolutionException")
                || log.contains("could not be resolved")) return Status.DEPENDENCY;
        if (log.contains("docker:")
                || log.contains("Unable to access jarfile")
                || log.contains("Could not create the Java Virtual Machine")
                || log.contains("No compiler is provided")) return Status.TOOL;
        if (generating) return Status.GENERATION;
        if (log.contains("COMPILATION ERROR")
                || log.contains("Compilation failure")
                || log.contains("error: ")
                || log.contains(".java:[")) return Status.COMPILER;
        return Status.BUILD;
    }

    static Stage stage(Runner.Exit exit, Path log, boolean generating, boolean produced)
            throws IOException {
        List<String> messages = new ArrayList<>();
        Status problem = null;
        try (var reader = Files.newBufferedReader(log)) {
            for (String line; (line = reader.readLine()) != null; ) {
                line = CODES.matcher(line).replaceAll("");
                Status category = classify(line, generating);
                if (category != Status.GENERATION
                        && category != Status.BUILD
                        && (problem == null
                                || category == Status.MEMORY
                                || category == Status.VALIDATION)) problem = category;
                if (line.contains("Error stacktraces are turned on.")) continue;
                if (INTERESTING.matcher(line).find() || line.startsWith("\t-"))
                    messages.add(line.strip());
            }
        }
        Status status =
                exit.timeout()
                        ? Status.TIMEOUT
                        : exit.code() == 0
                                ? (produced ? Status.PASS : Status.EMPTY)
                                : problem != null
                                        ? problem
                                        : generating ? Status.GENERATION : Status.BUILD;
        return new Stage(status, exit.code(), exit.millis(), messages);
    }

    static Stage generate(
            Runner r, Path job, String entry, Profile profile, boolean retry, int seconds)
            throws Exception {
        Path log = job.resolve("generate.log");
        var exit = r.generate(job, entry, profile, retry, log, seconds);
        return stage(
                exit,
                log,
                true,
                hasFile(under(job.resolve("generated"), profile.sourceDir()), profile.sources()));
    }

    static Stage compile(Runner r, Path job, Profile profile, int seconds) throws Exception {
        Path log = job.resolve("compile.log");
        var exit = r.compile(job, profile, log, seconds);
        return stage(exit, log, false, hasFile(job.resolve("generated"), profile.classes()));
    }

    static void report(Path dir, List<Case> cases, int expected, String rerun) throws IOException {
        var primary = new TreeMap<Status, Integer>();
        var retries = new TreeMap<Status, Integer>();
        int generated = 0;
        StringBuilder failures = new StringBuilder();
        for (Case c : cases) {
            if (c.first().generation.ok()) generated++;
            for (var a : c.attempts) {
                (a.mode.equals("retry") ? retries : primary).merge(a.outcome(), 1, Integer::sum);
                if (!a.passed())
                    failures.append("- ")
                            .append(c.identity())
                            .append(" · ")
                            .append(a.outcome())
                            .append(" · ")
                            .append(a.mode)
                            .append(" · `")
                            .append(rerun)
                            .append(" --case ")
                            .append(c.id)
                            .append(" --attempt ")
                            .append(a.mode)
                            .append("`\n");
            }
        }
        int compiled = primary.getOrDefault(Status.PASS, 0);
        save(
                dir.resolve("summary.json"),
                Map.of(
                        "expected",
                        expected,
                        "recorded",
                        cases.size(),
                        "generated",
                        generated,
                        "compiled",
                        compiled,
                        "primary",
                        primary,
                        "retries",
                        retries));
        Files.writeString(
                dir.resolve("summary.md"),
                "# "
                        + dir.getFileName()
                        + "\n\nRecorded "
                        + cases.size()
                        + " of "
                        + expected
                        + " primary cases. Generated "
                        + generated
                        + " of "
                        + expected
                        + ". Compiled "
                        + compiled
                        + " of "
                        + generated
                        + " generated projects.\n\nPrimary outcomes `"
                        + primary
                        + "`\n\nRetry outcomes `"
                        + retries
                        + "`\n\n## Failures\n\n"
                        + "The commands use the original local paths.\n\n"
                        + failures);
    }

    static Map<String, Case> load(Path dir, DiskSpace disk) throws IOException {
        Map<String, Case> cases = new TreeMap<>();
        try (var files = Files.newDirectoryStream(dir.resolve("cases"), "*.json")) {
            for (var file : files) {
                disk.poll();
                Case c = JSON.readValue(Files.readAllBytes(file), Case.class);
                cases.put(c.identity(), c);
            }
        }
        return cases;
    }

    private static Map<String, Case> completedCases(Path dir, DiskSpace disk) throws IOException {
        var path = dir.resolve("summary.json");
        if (!Files.isRegularFile(path)) throw new IOException("Unfinished survey: " + dir);
        var summary = JSON.readTree(Files.readAllBytes(path));
        var cases = load(dir, disk);
        if (cases.values().stream().anyMatch(Case::pendingRetry)
                || cases.size() != summary.path("expected").asInt(-1)
                || cases.size() != summary.path("recorded").asInt(-1))
            throw new IOException(
                    "Missing or unexpected cases in "
                            + dir
                            + ". Check the inventory and resume the run.");
        return cases;
    }

    static String normalize(String message) {
        return message.replaceAll("(?:[A-Za-z]:)?[^\\s]*[\\\\/]generated[\\\\/](?=src[\\\\/])", "")
                .replaceAll("(?:[A-Za-z]:)?[^\\s]*[\\\\/]input[\\\\/](?=files[\\\\/])", "")
                .replaceAll(
                        "\\d{4}-\\d{2}-\\d{2}[T"
                                + " ]\\d\\d:\\d\\d:\\d\\d(?:\\.\\d+)?(?:Z|[+-]\\d\\d:\\d\\d)?",
                        "")
                .replaceAll(":\\[\\d+,\\d+\\]|(?<=\\.java):\\d+(?::\\d+)?", "")
                .replaceAll("\\s+", " ")
                .strip();
    }

    private static Map<String, Integer> messages(Attempt a) {
        Map<String, Integer> result = new TreeMap<>();
        a.generation.diagnostics.forEach(
                m -> result.merge("generation " + normalize(m), 1, Integer::sum));
        a.compilation.diagnostics.forEach(
                m -> result.merge("compilation " + normalize(m), 1, Integer::sum));
        return result;
    }

    record Outcomes(Status generation, Status compilation) {
        static Outcomes of(Attempt attempt) {
            return attempt == null
                    ? null
                    : new Outcomes(attempt.generation.status, attempt.compilation.status);
        }
    }

    record Difference(
            String api,
            String attempt,
            String change,
            Status before,
            Status after,
            Outcomes stagesBefore,
            Outcomes stagesAfter,
            Map<String, Integer> diagnosticDeltas,
            Map<String, Integer> persistentDiagnostics) {}

    static Difference diff(String id, String mode, Attempt a, Attempt b, boolean comparable) {
        var deltas = new TreeMap<String, Integer>();
        var persistent = new TreeMap<String, Integer>();
        if (a != null && b != null) {
            deltas.putAll(messages(b));
            messages(a)
                    .forEach(
                            (m, n) -> {
                                if (deltas.containsKey(m))
                                    persistent.put(m, Math.min(n, deltas.get(m)));
                                deltas.merge(m, -n, Integer::sum);
                            });
            deltas.values().removeIf(x -> x == 0);
        }
        String change;
        if (a == null || b == null) change = "unmatched";
        else if (!comparable) change = "inputs or environment changed";
        else if (a.outcome().blocked() || b.outcome().blocked()) change = "blocked";
        else if (a.passed() != b.passed()) change = b.passed() ? "fixed" : "regression";
        else if (a.outcome() != b.outcome()) change = "failure changed";
        else if (!deltas.isEmpty()) change = "diagnostics changed";
        else change = "unchanged";
        return new Difference(
                id,
                mode,
                change,
                a == null ? null : a.outcome(),
                b == null ? null : b.outcome(),
                Outcomes.of(a),
                Outcomes.of(b),
                deltas,
                persistent);
    }

    static void compare(Path left, Path right, Path output, DiskSpace disk) throws IOException {
        disk.watch(output.toAbsolutePath().getParent());
        disk.check();
        Run base = JSON.readValue(Files.readAllBytes(left.resolve("run.json")), Run.class);
        Run current = JSON.readValue(Files.readAllBytes(right.resolve("run.json")), Run.class);
        var a = completedCases(left, disk);
        var b = completedCases(right, disk);
        var ids = new TreeSet<>(a.keySet());
        ids.addAll(b.keySet());
        var changes = new ArrayList<Difference>();
        Map<String, Map<String, Integer>> totals = new TreeMap<>();
        boolean sameTools =
                base.schema == current.schema
                        && base.heap.equals(current.heap)
                        && Objects.equals(base.maxYamlCodePoints, current.maxYamlCodePoints)
                        && base.tools.equals(current.tools)
                        && base.environment.equals(current.environment)
                        && base.build.runner().equals(current.build.runner());
        for (String id : ids) {
            disk.poll();
            Case x = a.get(id), y = b.get(id);
            boolean compatible =
                    sameTools
                            && x != null
                            && y != null
                            && Objects.equals(x.inputs, y.inputs)
                            && fingerprint(x.settings).equals(fingerprint(y.settings))
                            && x.timeout == y.timeout;
            for (String mode : List.of("default", "retry")) {
                Attempt old = find(x, mode), next = find(y, mode);
                if (old == null && next == null) continue;
                Difference d = diff(id, mode, old, next, compatible);
                changes.add(d);
                totals.computeIfAbsent(mode, k -> new TreeMap<>()).merge(d.change, 1, Integer::sum);
            }
        }
        Map<String, List<String>> additions = new TreeMap<>();
        current.available.forEach(
                (key, values) -> {
                    var added = new TreeSet<>(values);
                    added.removeAll(base.available.getOrDefault(key, List.of()));
                    if (!added.isEmpty()) additions.put(key, List.copyOf(added));
                });
        disk.check();
        save(
                output,
                Map.of(
                        "baseline",
                        base,
                        "candidate",
                        current,
                        "sameToolsAndRunner",
                        sameTools,
                        "newOptionsToReview",
                        additions,
                        "counts",
                        totals,
                        "cases",
                        changes));
        System.out.println("Comparison " + totals + " -> " + output);
    }

    static Attempt find(Case c, String mode) {
        return c == null
                ? null
                : c.attempts.stream().filter(a -> a.mode.equals(mode)).findFirst().orElse(null);
    }
}
