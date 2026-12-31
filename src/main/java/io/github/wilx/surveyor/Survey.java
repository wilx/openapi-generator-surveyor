package io.github.wilx.surveyor;

import static io.github.wilx.surveyor.FilesEx.*;
import static io.github.wilx.surveyor.Results.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

final class Survey {
    private final Runner runner;
    private final Plan plan;
    private final Path output;
    private final Inputs.Cache cache;
    private final Semaphore generation, compilation;
    private Run run;

    Survey(Runner runner, Path output) {
        this.runner = runner;
        this.plan = runner.plan;
        this.output = output;
        cache = new Inputs.Cache(plan.cache, plan.manifest.allowHosts, null, plan.disk);
        generation = new Semaphore(plan.generators, true);
        compilation = new Semaphore(plan.compilers, true);
    }

    private static <T> T limited(Semaphore slots, Callable<T> task) throws Exception {
        slots.acquire();
        try {
            return task.call();
        } finally {
            slots.release();
        }
    }

    private String key(Inputs.Snapshot snapshot, String profile, Plan.Profile settings, int timeout)
            throws IOException {
        return fingerprint(
                List.of(
                        run.schema(),
                        run.build(),
                        run.artifacts(),
                        run.catalog(),
                        run.tools(),
                        run.environment(),
                        run.heap(),
                        run.maxYamlCodePoints(),
                        run.profiles().get(plan.variant(profile, settings)),
                        snapshot,
                        profile,
                        settings,
                        timeout));
    }

    private Case evaluate(
            String file,
            String profile,
            Path destination,
            boolean resume,
            Case original,
            String mode)
            throws Exception {
        String id = fingerprint(List.of(file, profile)).substring(0, 20);
        Path record = destination.resolve("cases").resolve(id + ".json");
        var settings = plan.catalog.get(profile).with(plan.manifest.overrides.get(file));
        int timeout = plan.timeout(file);
        Case previous =
                resume && Files.exists(record)
                        ? JSON.readValue(Files.readAllBytes(record), Case.class)
                        : null;
        plan.disk.check();
        Path job = Files.createTempDirectory("surveyor-case-");
        try {
            Inputs.Snapshot snapshot;
            List<Attempt> attempts = new ArrayList<>();
            try {
                snapshot = new Inputs(plan, job.resolve("input"), cache).stage(file);
            } catch (IOException | IllegalArgumentException e) {
                if (previous != null) {
                    if (previous.inputs() != null
                            || !previous.first()
                                    .generation()
                                    .diagnostics()
                                    .equals(List.of(e.toString())))
                        throw new IOException(
                                "Changed input for " + file + ". Use a new --out.", e);
                    return previous;
                }
                if (original != null && original.inputs() != null)
                    throw new IOException("Cannot restore original input: " + file, e);
                plan.disk.check();
                var reason = e.toString();
                var result =
                        new Case(
                                id,
                                file,
                                profile,
                                "unresolved",
                                null,
                                settings,
                                timeout,
                                List.of(
                                        new Attempt(
                                                mode, Stage.error(Status.INPUT, reason), SKIP)));
                Files.createDirectories(destination.resolve("logs"));
                Files.writeString(destination.resolve("logs/" + id + "-input.log"), reason);
                save(record, result);
                System.out.printf("%s %s [INPUT] %s%n", id, result.identity(), reason);
                return result;
            }
            String key = key(snapshot, profile, settings, timeout);
            if (previous != null) {
                if (!previous.key().equals(key))
                    throw new IOException("Changed input for " + file + ". Use a new --out.");
                System.out.println("Reused " + previous.identity());
                if (!previous.pendingRetry()) return previous;
                attempts.add(previous.first());
            }
            if (original != null && !original.key().equals(key))
                throw new IOException("Input, build or configuration changed for " + file);
            String verification = run.profiles().get(plan.variant(profile, settings));
            if (!verification.equals("verified")) {
                attempts.add(new Attempt(mode, Stage.error(Status.PROFILE, verification), SKIP));
            } else {
                if (previous == null)
                    attempts.add(execute(job, snapshot, settings, id, mode, timeout, destination));
                if (original == null && attempts.get(0).outcome() == Status.VALIDATION) {
                    // Checkpoint the primary attempt before starting the retry in a fresh
                    // directory.
                    if (previous == null)
                        save(
                                record,
                                new Case(
                                        id, file, profile, key, snapshot, settings, timeout,
                                        attempts));
                    removeTemp(job);
                    plan.disk.check();
                    job = Files.createTempDirectory("surveyor-retry-");
                    if (!snapshot.equals(
                            new Inputs(plan, job.resolve("input"), cache).stage(file)))
                        throw new IOException("Inputs changed during retry: " + file);
                    attempts.add(
                            execute(job, snapshot, settings, id, "retry", timeout, destination));
                }
            }
            Case result = new Case(id, file, profile, key, snapshot, settings, timeout, attempts);
            plan.disk.check();
            save(record, result);
            System.out.printf(
                    "%s %s %s%n",
                    id, result.identity(), attempts.stream().map(Attempt::outcome).toList());
            return result;
        } finally {
            if (Files.exists(job)) removeTemp(job);
        }
    }

    private Attempt execute(
            Path job,
            Inputs.Snapshot input,
            Plan.Profile profile,
            String id,
            String mode,
            int timeout,
            Path destination)
            throws Exception {
        Stage gen;
        Stage build = SKIP;
        try {
            gen =
                    limited(
                            generation,
                            () ->
                                    generate(
                                            runner,
                                            job,
                                            input.entry(),
                                            profile,
                                            mode.equals("retry"),
                                            timeout));
        } catch (IOException e) {
            gen = Stage.error(Status.TOOL, e.toString());
        }
        plan.disk.check();
        if (gen.ok()) {
            try {
                build = limited(compilation, () -> compile(runner, job, profile, timeout));
            } catch (IOException e) {
                build = Stage.error(Status.TOOL, e.toString());
            }
        }
        plan.disk.check();
        var attempt = new Attempt(mode, gen, build);
        if (!attempt.passed()) {
            var logs =
                    Files.createDirectories(destination.resolve("logs").resolve(id).resolve(mode));
            for (String file : List.of("generate.log", "compile.log")) {
                var path = job.resolve(file);
                if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    Files.copy(path, logs.resolve(file), StandardCopyOption.REPLACE_EXISTING);
            }
            plan.disk.check();
            save(logs.resolve("attempt.json"), attempt);
        }
        return attempt;
    }

    void rerun(String id, String mode) throws Exception {
        Case c =
                JSON.readValue(
                        Files.readAllBytes(output.resolve("cases/" + id + ".json")), Case.class);
        if (find(c, mode) == null) throw new IOException("No such attempt: " + mode);
        Path target =
                Files.createTempDirectory(
                        Files.createDirectories(output.resolve("reruns")), id + "-");
        run = Catalog.inspect(runner, target.resolve("checks"));
        save(target.resolve("run.json"), run);
        evaluate(c.path(), c.profile(), target, false, c, mode);
        System.out.println("Rerun saved to " + target);
    }

    boolean run(Inputs.Selection selection, boolean resume) throws Exception {
        Path meta = output.resolve("run.json");
        Path inventory = output.resolve("inventory.json");
        if (Files.exists(meta) && !resume)
            throw new IOException("Results exist. Use --resume or change --out: " + output);
        run = Catalog.inspect(runner, output.resolve("checks"));
        if (Files.exists(meta)) {
            var saved = JSON.readValue(Files.readAllBytes(meta), Run.class);
            if (!saved.equals(run)
                    || !JSON.readTree(Files.readAllBytes(inventory))
                            .equals(JSON.valueToTree(selection)))
                throw new IOException(
                        "Build, tools, profiles or inventory changed. Use a new --out.");
        }
        plan.disk.check();
        save(inventory, selection);
        save(meta, run);
        Files.createDirectories(output.resolve("cases"));
        int expected = selection.files().size() * plan.manifest.profiles.size();
        var results = new ArrayList<Case>();
        // Fixed case workers bound both queued projects and the number of open working directories.
        int capacity = plan.generators + plan.compilers;
        var pool = Executors.newFixedThreadPool(capacity);
        var completion = new ExecutorCompletionService<Case>(pool);
        int pending = 0;
        try {
            for (String file : selection.files()) {
                for (String profile : plan.manifest.profiles) {
                    if (pending == capacity) {
                        results.add(completion.take().get());
                        pending--;
                    }
                    plan.disk.poll();
                    completion.submit(
                            () -> evaluate(file, profile, output, resume, null, "default"));
                    pending++;
                }
            }
            while (pending-- > 0) results.add(completion.take().get());
        } catch (ExecutionException e) {
            if (e.getCause() instanceof DiskSpace.Stop stop) throw stop;
            throw e;
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(30, TimeUnit.SECONDS);
        }
        if (!run.artifacts().equals(runner.artifacts()))
            throw new IOException("Build changed during run: " + runner.build.id());
        results.sort(Comparator.comparing(Case::identity));
        plan.disk.check();
        report(output, results, expected, plan.rerunCommand(output));
        return run.profiles().values().stream().allMatch("verified"::equals);
    }
}
