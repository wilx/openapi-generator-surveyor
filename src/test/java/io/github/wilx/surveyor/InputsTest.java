package io.github.wilx.surveyor;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import picocli.CommandLine;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

class InputsTest {
    @TempDir Path temp;
    final DiskSpace disk = new DiskSpace();

    private Plan plan(Path root, String... inputs) throws IOException {
        var opts = new Surveyor(disk);
        opts.root = root;
        opts.inputs = List.of(inputs);
        return new Plan(opts);
    }

    @Test
    void discoverRootsButKeepSharedFilesAndExplicitBadInputs() throws Exception {
        Path root = Files.createDirectories(temp.resolve("apis"));
        Files.createDirectory(root.resolve("one"));
        Files.writeString(
                root.resolve("one/openapi.yaml"),
                "openapi: 3.0.3\nschema:\n  $ref: ../money.yml\n");
        Files.writeString(
                root.resolve("swagger.json"),
                "{\"swagger\":\"2.0\", \"schema\":{\"$ref\":\"./money.yml\"}}");
        Files.writeString(root.resolve("money.yml"), "type: string");
        Files.writeString(root.resolve("bad.yaml"), "[");
        var plan = plan(root, ".", "**/openapi.yaml", "one/openapi.yaml", "bad.yaml");
        var selected = Inputs.discover(plan);
        assertEquals(Set.of("one/openapi.yaml", "swagger.json", "bad.yaml"), selected.files());
        assertEquals(Set.of("money.yml"), selected.skipped().keySet());
        var cache = new Inputs.Cache(temp, List.of(), null, disk);
        for (String file : List.of("one/openapi.yaml", "swagger.json")) {
            Path stage = Files.createTempDirectory(temp, "stage");
            var snapshot = new Inputs(plan, stage, cache).stage(file);
            assertEquals(Set.of(file, "money.yml"), snapshot.contents().keySet());
            assertEquals(-1, Files.mismatch(root.resolve(file), stage.resolve(snapshot.entry())));
        }
    }

    @Test
    void cacheNestedReferencesWithCyclesAndDetectTampering() throws Exception {
        var plan = plan(temp);
        var requests = new AtomicInteger();
        var online =
                new Inputs.Cache(
                        temp.resolve("cache"),
                        List.of("schemas.example"),
                        uri -> {
                            requests.incrementAndGet();
                            return (uri.getPath().equals("/first")
                                            ? "$ref: ./second"
                                            : "$ref: /first#/items")
                                    .getBytes();
                        },
                        disk);
        Files.writeString(
                temp.resolve("spec.yaml"),
                "schema: { $ref: 'https://schemas.example/first#/items' }");
        var first = new Inputs(plan, temp.resolve("a"), online).stage("spec.yaml");
        assertEquals(2, requests.get());
        assertEquals(2, first.remotes().size());
        assertFalse(Files.readString(temp.resolve("a/files/spec.yaml")).contains("https://"));
        var offline = new Inputs.Cache(online.directory, online.hosts, null, disk);
        assertEquals(first, new Inputs(plan, temp.resolve("b"), offline).stage("spec.yaml"));
        var blocked = new Inputs.Cache(online.directory, List.of(), online.fetch, disk);
        assertThrows(
                IOException.class,
                () -> new Inputs(plan, temp.resolve("c"), blocked).stage("spec.yaml"));
        try (var files = Files.list(online.directory)) {
            Files.writeString(
                    files.filter(f -> !f.toString().endsWith(".json")).findFirst().orElseThrow(),
                    "changed");
        }
        assertThrows(
                IOException.class,
                () -> new Inputs(plan, temp.resolve("d"), online).stage("spec.yaml"));
        assertEquals(2, requests.get());
    }

    @Test
    void rejectsExternalPaths() throws Exception {
        var root = Files.createDirectory(temp.resolve("inputs"));
        Files.writeString(root.resolve("api.yaml"), "$ref: ../other.yaml");
        Files.writeString(temp.resolve("other.yaml"), "type: object");
        assertThrows(
                IOException.class,
                () ->
                        new Inputs(
                                        plan(root),
                                        temp.resolve("stage"),
                                        new Inputs.Cache(temp, List.of(), null, disk))
                                .stage("api.yaml"));
    }

    @Test
    void largeDocumentsAreDiscoveredAndTheirReferencesStaged() throws Exception {
        Path root = Files.createDirectory(temp.resolve("apis"));
        String padding = ("#" + "x".repeat(1022) + "\n").repeat(3 * 1024);
        Files.writeString(
                root.resolve("large.yaml"),
                "openapi: 3.0.3\n" + padding + "schema: {$ref: shared.yaml}\n");
        Files.writeString(root.resolve("shared.yaml"), "type: object");
        var defaults = plan(root, ".");
        assertEquals(33_554_432, defaults.maxYamlCodePoints);

        var opts = new Surveyor(disk);
        opts.manifest =
                Files.writeString(
                        temp.resolve("survey.yaml"),
                        "root: apis\ninclude: ['.']\nmaxYamlCodePoints: 3145728\n");
        var smaller = new Plan(opts);
        assertEquals(3_145_728, smaller.maxYamlCodePoints);
        assertTrue(Inputs.discover(smaller).skipped().get("large.yaml").contains("3145728"));

        // Constructing another plan must not change the default plan's parser.
        assertEquals(Set.of("large.yaml"), Inputs.discover(defaults).files());
        var cache = new Inputs.Cache(temp, List.of(), null, disk);
        var snapshot = new Inputs(defaults, temp.resolve("stage"), cache).stage("large.yaml");
        assertEquals(Set.of("large.yaml", "shared.yaml"), snapshot.contents().keySet());
    }

    @Test
    void commandLineOverridesManifestAndRequiresAPositiveLimit() throws Exception {
        var opts = new Surveyor();
        var manifest = Files.writeString(temp.resolve("limits.yaml"), "maxYamlCodePoints: 0\n");
        opts.manifest = manifest;
        assertThrows(IllegalArgumentException.class, () -> new Plan(opts));
        new CommandLine(opts)
                .parseArgs("run", "-m", manifest.toString(), "--max-yaml-code-points", "5000");
        var plan = new Plan(opts);
        assertEquals(5000, plan.maxYamlCodePoints);
        assertTrue(
                plan.rerunCommand(temp.resolve("release")).contains("--max-yaml-code-points 5000"));
        opts.maxYamlCodePoints = -1;
        assertThrows(IllegalArgumentException.class, () -> new Plan(opts));
    }

    @Test
    void manifestControlsExactlyOneCase() throws Exception {
        var cli = new Surveyor();
        cli.manifest = temp.resolve("survey.yaml");
        Files.writeString(
                cli.manifest,
                """
                include: [one.yaml, two.yaml]
                timeoutSeconds: 30
                overrides:
                  one.yaml:
                    timeoutSeconds: 50
                    options: {useBeanValidation: true}
                """);
        var p = new Plan(cli);
        assertEquals(50, p.timeout("one.yaml"));
        assertEquals(30, p.timeout("two.yaml"));
        assertEquals(2, p.variants().size());
        assertEquals(temp, p.root);
        cli.generateJobs = 0;
        assertThrows(IllegalArgumentException.class, () -> new Plan(cli));
    }
}
