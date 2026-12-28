package io.github.wilx.surveyor;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

class DiskSpaceTest {
    @TempDir Path temp;

    @Test
    void exactThresholdAndStickyFailure() {
        var available = new AtomicLong(1_073_741_824L);
        var disk = new DiskSpace(p -> available.get());
        disk.watch(temp);
        disk.check();
        available.decrementAndGet();
        var error = assertThrows(DiskSpace.Stop.class, disk::check);
        assertTrue(error.getMessage().contains(temp.toString()));
        assertTrue(error.getMessage().contains("1073741823"));
        assertTrue(error.getMessage().contains("1 GiB"));
        available.set(Long.MAX_VALUE);
        assertThrows(DiskSpace.Stop.class, disk::poll);
    }

    @Test
    void refusesToProceedWhenSpaceCannotBeMeasured() {
        var disk =
                new DiskSpace(
                        p -> {
                            throw new IOException("unavailable");
                        });
        disk.watch(temp);
        assertTrue(
                assertThrows(DiskSpace.Stop.class, disk::check)
                        .getMessage()
                        .contains("unavailable"));
    }

    @Test
    void checksEverySelectedDestinationBeforeDiscoveryOrOutput() throws Exception {
        Path manifest =
                Files.writeString(
                        temp.resolve("survey.yaml"),
                        """
                        root: missing
                        allowHosts: [schemas.example]
                        builds:
                          - {id: first, runner: cli, version: 7.29.0}
                          - {id: second, runner: plugin, version: 7.29.0, repository: other-m2}
                        """);
        var tmp = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize();
        var output = temp.resolve("results");
        var repo = temp.resolve("m2");
        var cache = temp.resolve("cache");
        var other = temp.resolve("other-m2");
        for (var action : Surveyor.Action.values()) {
            List<Path> targets =
                    switch (action) {
                        case prepare -> List.of(tmp, repo, other, cache);
                        case run ->
                                List.of(
                                        tmp,
                                        repo,
                                        other,
                                        output.resolve("first"),
                                        output.resolve("second"));
                        case rerun -> List.of(tmp, other, output.resolve("second/reruns"));
                        case compare -> List.of(output);
                    };
            for (var target : targets) {
                var cli = new Surveyor(new DiskSpace(p -> p.equals(target) ? 0 : Long.MAX_VALUE));
                cli.command = action;
                cli.manifest = manifest;
                cli.out = output;
                cli.repo = repo;
                cli.cache = cache;
                if (action == Surveyor.Action.rerun) {
                    cli.build = "second";
                    cli.caseId = "test";
                }
                if (action == Surveyor.Action.compare) {
                    cli.out = output.resolve("comparison.json");
                    cli.inputs = List.of("missing1", "missing2");
                }
                assertEquals(1, cli.call(), action + " " + target);
                assertFalse(Files.exists(output));
                assertFalse(Files.exists(repo));
                assertFalse(Files.exists(cache));
            }
        }
    }

    @Test
    void detectsLowSpaceWhileAChildIsRunningAndStopsIt() throws Exception {
        var pid = temp.resolve("pid");
        var disk = new DiskSpace(p -> Files.exists(pid) ? 0 : Long.MAX_VALUE);
        disk.watch(temp);
        var plan = new Plan(new Surveyor(disk));
        var runner = new Runner(plan, plan.manifest.builds.get(0), false);
        var command =
                List.of(
                        "java",
                        "-cp",
                        System.getProperty("java.class.path"),
                        Child.class.getName(),
                        pid.toString());
        assertThrows(
                DiskSpace.Stop.class,
                () -> runner.execute(temp, command, true, false, temp.resolve("child.log"), 15));
        var child = ProcessHandle.of(Long.parseLong(Files.readString(pid)));
        if (child.isPresent()) child.get().onExit().get(5, TimeUnit.SECONDS);
        assertFalse(child.map(ProcessHandle::isAlive).orElse(false));
    }

    public static class Child {
        public static void main(String[] args) throws Exception {
            Files.writeString(Path.of(args[0]), Long.toString(ProcessHandle.current().pid()));
            Thread.sleep(30_000);
        }
    }
}
