package io.github.wilx.surveyor;

import static io.github.wilx.surveyor.FilesEx.*;
import static io.github.wilx.surveyor.Plan.*;

import picocli.CommandLine;
import picocli.CommandLine.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Callable;

@Command(
        name = "surveyor",
        mixinStandardHelpOptions = true,
        version = "surveyor 0.1.0-SNAPSHOT",
        description =
                "Prepare toolchains, run OpenAPI client surveys, rerun cases or compare saved"
                        + " builds.")
public final class Surveyor implements Callable<Integer> {
    final DiskSpace disk;

    public Surveyor() {
        this(new DiskSpace());
    }

    Surveyor(DiskSpace disk) {
        this.disk = disk;
    }

    enum Action {
        prepare,
        run,
        rerun,
        compare
    }

    @Parameters(index = "0", description = "Command: prepare, run, rerun, compare")
    Action command;

    @Parameters(
            index = "1..*",
            arity = "0..*",
            description = "Paths or globs relative to root. For compare: two build directories.")
    List<String> inputs = new ArrayList<>();

    @Option(
            names = {"-m", "--manifest"},
            description = "Survey YAML. Input paths override its include list.")
    Path manifest;

    @Option(names = "--root", description = "Override the input root.")
    Path root;

    @Option(names = "--catalog", description = "Trusted client catalog YAML.")
    Path catalog;

    @Option(names = "--out", description = "Results directory, or JSON file for compare.")
    Path out;

    @Option(names = "--cache", description = "Schema cache (default: .surveyor/schemas).")
    Path cache = Path.of(".surveyor/schemas");

    @Option(names = "--repo", description = "Dedicated Maven repository (default: .surveyor/m2).")
    Path repo = Path.of(".surveyor/m2");

    @Option(names = "--maven", description = "Maven executable used on the host.")
    String maven = "mvn";

    @Option(names = "--build", description = "Select one build ID.")
    String build;

    @Option(
            names = "--container",
            negatable = true,
            description = "Use Docker for jobs. Prepare always runs locally.")
    Boolean container;

    @Option(names = "--generate-jobs", description = "Concurrent generator JVMs.")
    Integer generateJobs;

    @Option(names = "--compile-jobs", description = "Concurrent compiler jobs.")
    Integer compileJobs;

    @Option(
            names = "--max-yaml-code-points",
            description =
                    "Maximum code points per YAML input document (default "
                            + DEFAULT_MAX_YAML_CODE_POINTS
                            + ").")
    Integer maxYamlCodePoints;

    @Option(names = "--resume", description = "Reuse completed cases with identical fingerprints.")
    boolean resume;

    @Option(names = "--case", description = "Case ID for rerun.")
    String caseId;

    @Option(names = "--attempt", description = "Rerun default or retry.")
    String attempt = "default";

    public static void main(String[] args) {
        System.exit(new CommandLine(new Surveyor()).execute(args));
    }

    @Override
    public Integer call() throws Exception {
        try {
            return execute();
        } catch (DiskSpace.Stop stop) {
            System.err.println("Surveyor stopped. " + stop.getMessage());
            if (command == Action.run)
                System.err.println("Repeat the run with --resume to reuse completed cases.");
            return 1;
        }
    }

    private int execute() throws Exception {
        if (command == Action.compare) {
            if (inputs.size() != 2)
                throw new IllegalArgumentException("Expected baseline and candidate directories");
            Results.compare(
                    Path.of(inputs.get(0)),
                    Path.of(inputs.get(1)),
                    (out == null ? Path.of("results/comparison.json") : out).toAbsolutePath(),
                    disk);
            return 0;
        }
        Plan plan = new Plan(this);
        Path output = (out == null ? Path.of("results") : out).toAbsolutePath().normalize();
        if (command == Action.rerun
                && (build == null
                        || caseId == null
                        || !Set.of("default", "retry").contains(attempt)))
            throw new IllegalArgumentException(
                    "rerun requires --build ID --case ID [--attempt default|retry]");
        boolean prepare = command == Action.prepare;
        var runners = new ArrayList<Runner>();
        disk.watch(Path.of(System.getProperty("java.io.tmpdir")));
        if (prepare && !plan.manifest.allowHosts.isEmpty()) disk.watch(plan.cache);
        for (Build b : plan.manifest.builds) {
            if (build != null && !build.equals(b.id())) continue;
            var runner = new Runner(plan, b, prepare);
            runners.add(runner);
            if (!runner.docker) disk.watch(runner.repository);
            if (!prepare) {
                Path target = output.resolve(b.id());
                disk.watch(command == Action.rerun ? target.resolve("reruns") : target);
            }
        }
        if (runners.isEmpty()) throw new IllegalArgumentException("Unknown build " + build);
        disk.check();
        Inputs.Selection selection = null;
        if (command == Action.run || (prepare && !plan.manifest.allowHosts.isEmpty())) {
            selection = Inputs.discover(plan);
            if (selection.files().isEmpty())
                throw new IOException("No inputs selected: " + selection.skipped());
            if (!selection.skipped().isEmpty())
                System.err.println("Skipped: " + selection.skipped());
            if (prepare) prefetch(plan, selection);
        }
        int code = 0;
        for (Runner runner : runners) {
            disk.check();
            var b = runner.build;
            System.out.printf(
                    "%s %s (%s)%n", command, b.id(), runner.docker ? "container" : "local");
            if (prepare) {
                Catalog.prepare(runner);
            } else {
                var survey = new Survey(runner, output.resolve(b.id()));
                if (command == Action.rerun) survey.rerun(name(caseId), attempt);
                else if (!survey.run(selection, resume)) code = 1;
            }
        }
        disk.check();
        return code;
    }

    private static void prefetch(Plan plan, Inputs.Selection selection) throws Exception {
        var cache =
                new Inputs.Cache(plan.cache, plan.manifest.allowHosts, Inputs::download, plan.disk);
        for (String file : selection.files()) {
            plan.disk.poll();
            Path tmp = Files.createTempDirectory("surveyor-schema");
            try {
                new Inputs(plan, tmp, cache).stage(file);
            } catch (IOException | IllegalArgumentException e) {
                System.err.println("Unresolved input " + file + ": " + e.getMessage());
            } finally {
                removeTemp(tmp);
            }
        }
    }
}
