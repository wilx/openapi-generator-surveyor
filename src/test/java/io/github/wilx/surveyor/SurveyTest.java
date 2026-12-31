package io.github.wilx.surveyor;

import static io.github.wilx.surveyor.FilesEx.*;
import static io.github.wilx.surveyor.Results.*;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

class SurveyTest {
    @TempDir Path temp;

    // Deterministic generator and compiler stand-ins exercise the real scheduler and on-disk
    // results.
    static class Fixture extends Runner {
        final AtomicInteger activeGen = new AtomicInteger(), activeCompile = new AtomicInteger();
        final AtomicInteger genPeak = new AtomicInteger(), compilePeak = new AtomicInteger();
        final CountDownLatch twoCompilers = new CountDownLatch(2);
        final Queue<String> calls = new ConcurrentLinkedQueue<>();

        Fixture(Plan p) {
            super(p, p.manifest.builds.get(0), false);
        }

        @Override
        Map<String, String> artifacts() {
            return Map.of("jar", "hash");
        }

        @Override
        String inspect(Path dir, String... options) {
            return "";
        }

        @Override
        String tools(Path dir) {
            return "test tools";
        }

        @Override
        Exit generate(
                Path job, String entry, Plan.Profile profile, boolean retry, Path log, int timeout)
                throws Exception {
            genPeak.accumulateAndGet(activeGen.incrementAndGet(), Math::max);
            try {
                String file = Path.of(entry).getFileName().toString();
                if (!file.equals("probe.yaml")) calls.add(file + (retry ? "/retry" : ""));
                String message =
                        switch (file) {
                            case "validation.yaml" -> retry ? "" : "SpecValidationException";
                            case "oom.yaml" -> "java.lang.OutOfMemoryError";
                            default -> "";
                        };
                Files.writeString(log, message);
                if (file.equals("timeout.yaml")) return new Exit(-1, 20, true);
                if (!message.isBlank()) return new Exit(1, 10, false);
                var out = job.resolve("generated");
                for (var pair : profile.evidence().entrySet()) {
                    Path dest = out.resolve(pair.getKey());
                    Files.createDirectories(dest.getParent());
                    Files.writeString(dest, String.join("\n", pair.getValue()));
                }
                Files.writeString(job.resolve("id"), file);
                return new Exit(0, 5, false);
            } finally {
                activeGen.decrementAndGet();
            }
        }

        @Override
        Exit compile(Path job, Plan.Profile profile, Path log, int timeout) throws Exception {
            compilePeak.accumulateAndGet(activeCompile.incrementAndGet(), Math::max);
            try {
                twoCompilers.countDown();
                if (!twoCompilers.await(5, TimeUnit.SECONDS))
                    throw new IOException("No compiler overlap");
                boolean missing = Files.readString(job.resolve("id")).equals("missing.yaml");
                Files.writeString(log, missing ? "Could not resolve dependencies" : "");
                if (missing) return new Exit(1, 1, false);
                Files.createDirectories(job.resolve("generated/target/classes"));
                Files.writeString(job.resolve("generated/target/classes/X.class"), "fixture");
                return new Exit(0, 2, false);
            } finally {
                activeCompile.decrementAndGet();
            }
        }
    }

    @Test
    void boundedStagesRetryFailureIsolationAndResume() throws Exception {
        var opts = new Surveyor();
        opts.root = temp.resolve("specs");
        Files.createDirectory(opts.root);
        opts.generateJobs = 1;
        opts.compileJobs = 2;
        var files =
                List.of(
                        "a.yaml",
                        "b.yaml",
                        "oom.yaml",
                        "missing.yaml",
                        "timeout.yaml",
                        "validation.yaml",
                        "z.yaml");
        for (String file : files) Files.writeString(opts.root.resolve(file), "openapi: 3.0.3");
        opts.inputs = files;
        var plan = new Plan(opts);
        var selection = Inputs.discover(plan);
        var fixture = new Fixture(plan);
        var out = temp.resolve("release");
        var survey = new Survey(fixture, out);
        assertTrue(survey.run(selection, false));
        assertEquals(1, fixture.genPeak.get());
        assertEquals(2, fixture.compilePeak.get());
        assertEquals(8, fixture.calls.size());
        var saved = load(out, opts.disk);
        assertEquals(7, saved.size());
        var validation = saved.get("validation.yaml [restclient-jackson]");
        assertEquals(Status.VALIDATION, validation.first().outcome());
        assertEquals(SKIP, validation.first().compilation());
        assertTrue(find(validation, "retry").passed());
        assertTrue(Files.exists(out.resolve("logs/" + validation.id() + "/default/generate.log")));
        assertEquals(Status.MEMORY, saved.get("oom.yaml [restclient-jackson]").first().outcome());
        assertEquals(
                Status.TIMEOUT, saved.get("timeout.yaml [restclient-jackson]").first().outcome());
        assertEquals(
                Status.DEPENDENCY,
                saved.get("missing.yaml [restclient-jackson]").first().outcome());
        assertTrue(saved.get("z.yaml [restclient-jackson]").first().passed());

        // Recreate an interrupted run with one unfinished case.
        fixture.calls.clear();
        var last = saved.get("z.yaml [restclient-jackson]");
        Files.delete(out.resolve("cases/" + last.id() + ".json"));
        assertThrows(
                IOException.class,
                () -> compare(out, out, temp.resolve("partial.json"), opts.disk));
        survey.run(selection, true);
        assertEquals(List.of("z.yaml"), List.copyOf(fixture.calls));
        assertEquals(7, load(out, opts.disk).size());
        // A crash between validation and retry must not run the primary attempt again.
        fixture.calls.clear();
        var checkpoint = out.resolve("cases/" + validation.id() + ".json");
        var partial = JSON.readTree(Files.readAllBytes(checkpoint));
        ((com.fasterxml.jackson.databind.node.ArrayNode) partial.get("attempts")).remove(1);
        save(checkpoint, partial);
        assertThrows(
                IOException.class,
                () -> compare(out, out, temp.resolve("partial.json"), opts.disk));
        survey.run(selection, true);
        assertEquals(List.of("validation.yaml/retry"), List.copyOf(fixture.calls));
        assertEquals(validation, load(out, opts.disk).get(validation.identity()));
        fixture.calls.clear();
        survey.rerun(validation.id(), "retry");
        assertTrue(fixture.calls.contains("validation.yaml/retry"));
        Files.delete(opts.root.resolve("validation.yaml"));
        assertThrows(ExecutionException.class, () -> survey.run(selection, true));
        assertEquals(validation, load(out, opts.disk).get(validation.identity()));
        Files.writeString(opts.root.resolve("validation.yaml"), "changed");
        assertThrows(IOException.class, () -> survey.rerun(validation.id(), "retry"));
        assertThrows(ExecutionException.class, () -> survey.run(selection, true));
    }

    @Test
    void diskStopLeavesCompletedCasesAndResumesOnlyUnfinishedWork() throws Exception {
        Path out = temp.resolve("results");
        var low = new AtomicBoolean();
        var disk = new DiskSpace(path -> low.get() ? 0 : DiskSpace.MINIMUM);
        disk.watch(out);
        var opts = new Surveyor(disk);
        opts.root = temp;
        var files = List.of("first.yaml", "second.yaml", "third.yaml");
        for (String file : files) Files.writeString(temp.resolve(file), "openapi: 3.0.3");
        opts.inputs = files;
        var plan = new Plan(opts);
        var selection = Inputs.discover(plan);
        var fixture =
                new Fixture(plan) {
                    @Override
                    Exit generate(
                            Path job,
                            String entry,
                            Plan.Profile profile,
                            boolean retry,
                            Path log,
                            int timeout)
                            throws Exception {
                        var result = super.generate(job, entry, profile, retry, log, timeout);
                        // With two case workers at least one result is saved before the third
                        // starts.
                        if (entry.endsWith("third.yaml")) low.set(true);
                        return result;
                    }
                };
        fixture.twoCompilers.countDown();
        var survey = new Survey(fixture, out);
        assertThrows(DiskSpace.Stop.class, () -> survey.run(selection, false));
        assertFalse(Files.exists(out.resolve("summary.json")));
        assertFalse(Files.exists(out.resolve("logs")));

        var fresh = new Surveyor();
        fresh.root = temp;
        var resumed = new Fixture(new Plan(fresh));
        resumed.twoCompilers.countDown();
        var completed = load(out, fresh.disk);
        assertFalse(completed.isEmpty());
        var unfinished = new TreeSet<>(files);
        completed.values().forEach(c -> unfinished.remove(c.path()));
        assertTrue(unfinished.contains("third.yaml"));
        assertTrue(new Survey(resumed, out).run(selection, true));
        assertEquals(unfinished, new TreeSet<>(resumed.calls));
        assertEquals(files.size(), load(out, fresh.disk).size());
    }

    @Test
    void yamlLimitIsPartOfRunAndCaseIdentity() throws Exception {
        var opts = new Surveyor();
        opts.root = temp;
        opts.inputs = List.of("oom.yaml");
        Files.writeString(temp.resolve("oom.yaml"), "openapi: 3.0.3");
        var plan = new Plan(opts);
        var selection = Inputs.discover(plan);
        var base = temp.resolve("base");
        new Survey(new Fixture(plan), base).run(selection, false);
        var meta = base.resolve("run.json");
        var saved = JSON.readValue(Files.readAllBytes(meta), Run.class);
        assertEquals(33_554_432, saved.maxYamlCodePoints());
        var original = load(base, opts.disk).values().iterator().next();

        opts.maxYamlCodePoints = 4_000_000;
        var changed = new Fixture(new Plan(opts));
        var existing = new Survey(changed, base);
        assertThrows(IOException.class, () -> existing.run(selection, true));
        assertThrows(IOException.class, () -> existing.rerun(original.id(), "default"));
        assertTrue(changed.calls.isEmpty());

        var next = temp.resolve("next");
        new Survey(changed, next).run(selection, false);
        assertEquals(
                4_000_000,
                JSON.readTree(Files.readAllBytes(next.resolve("run.json")))
                        .get("maxYamlCodePoints")
                        .asInt());
        var diff = temp.resolve("diff.json");
        compare(base, next, diff, opts.disk);
        assertEquals(
                "inputs or environment changed",
                JSON.readTree(Files.readAllBytes(diff)).at("/cases/0/change").asText());

        // Older run files remain readable, with an unknown parser limit.
        ObjectNode legacy = JSON.valueToTree(saved);
        legacy.remove("maxYamlCodePoints");
        save(meta, legacy);
        compare(base, next, diff, opts.disk);
        assertFalse(JSON.readTree(Files.readAllBytes(diff)).get("sameToolsAndRunner").asBoolean());
    }

    @Test
    void killsATimedOutProcess() throws Exception {
        var opts = new Surveyor();
        var plan = new Plan(opts);
        var runner = new Runner(plan, plan.manifest.builds.get(0), false);
        var exit =
                runner.execute(
                        temp,
                        List.of(
                                "java",
                                "-cp",
                                System.getProperty("java.class.path"),
                                Sleeper.class.getName()),
                        false,
                        false,
                        temp.resolve("log"),
                        1);
        assertTrue(exit.timeout());
    }

    public static class Sleeper {
        public static void main(String[] args) throws InterruptedException {
            Thread.sleep(60_000);
        }
    }
}
