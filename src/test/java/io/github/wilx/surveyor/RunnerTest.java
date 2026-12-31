package io.github.wilx.surveyor;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.*;
import java.util.*;

class RunnerTest {
    @TempDir Path job;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void yamlLimitAndHeapApplyOnlyToGeneratorJvms(boolean container) throws Exception {
        if (container)
            org.junit.jupiter.api.Assumptions.assumeTrue(
                    job.getFileSystem().supportedFileAttributeViews().contains("unix"));
        var opts = new Surveyor();
        opts.container = container;
        opts.maxYamlCodePoints = 12_345_678;
        var plan = new Plan(opts);
        var cli = new Runner(plan, plan.manifest.builds.get(0), false);
        var plugin =
                new Runner(
                        plan,
                        new Plan.Build("plugin", "plugin", "7.29.0", null, null, null),
                        false);
        var log = job.resolve("log");
        var java =
                cli.processBuilder(
                        job,
                        List.of("java", "-jar", "cli.jar", "generate"),
                        true,
                        false,
                        log,
                        "cli");
        int jar = java.command().indexOf("-jar");
        assertEquals(
                List.of("-Xmx16g", "-DmaxYamlCodePoints=12345678"),
                java.command().subList(jar - 2, jar));

        var maven =
                plugin.processBuilder(job, List.of("mvn", "generate"), true, false, log, "plugin");
        String options =
                container
                        ? maven.command().stream()
                                .filter(arg -> arg.startsWith("MAVEN_OPTS="))
                                .findFirst()
                                .orElseThrow()
                        : maven.environment().get("MAVEN_OPTS");
        assertTrue(options.endsWith("-Xmx16g -DmaxYamlCodePoints=12345678"));

        Files.createDirectory(job.resolve("generated"));
        var compile =
                plugin.processBuilder(job, List.of("mvn", "compile"), false, true, log, "compile");
        assertFalse(compile.environment().containsKey("MAVEN_OPTS"));
        assertFalse(
                compile.command().stream()
                        .anyMatch(
                                arg -> arg.contains("maxYamlCodePoints") || arg.contains("-Xmx")));
    }
}
