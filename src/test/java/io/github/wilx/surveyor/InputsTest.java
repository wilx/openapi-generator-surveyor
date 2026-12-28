package io.github.wilx.surveyor;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

class InputsTest {
    @TempDir Path temp;
    final DiskSpace disk = new DiskSpace();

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
        var selected =
                Inputs.discover(
                        root,
                        List.of(".", "**/openapi.yaml", "one/openapi.yaml", "bad.yaml"),
                        disk);
        assertEquals(Set.of("one/openapi.yaml", "swagger.json", "bad.yaml"), selected.files());
        assertEquals(Set.of("money.yml"), selected.skipped().keySet());
        var cache = new Inputs.Cache(temp, List.of(), null, disk);
        for (String file : List.of("one/openapi.yaml", "swagger.json")) {
            Path stage = Files.createTempDirectory(temp, "stage");
            var snapshot = new Inputs(root, stage, cache).stage(file);
            assertEquals(Set.of(file, "money.yml"), snapshot.contents().keySet());
            assertEquals(-1, Files.mismatch(root.resolve(file), stage.resolve(snapshot.entry())));
        }
    }

    @Test
    void cacheNestedReferencesWithCyclesAndDetectTampering() throws Exception {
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
        var first = new Inputs(temp, temp.resolve("a"), online).stage("spec.yaml");
        assertEquals(2, requests.get());
        assertEquals(2, first.remotes().size());
        assertFalse(Files.readString(temp.resolve("a/files/spec.yaml")).contains("https://"));
        var offline = new Inputs.Cache(online.directory, online.hosts, null, disk);
        assertEquals(first, new Inputs(temp, temp.resolve("b"), offline).stage("spec.yaml"));
        var blocked = new Inputs.Cache(online.directory, List.of(), online.fetch, disk);
        assertThrows(
                IOException.class,
                () -> new Inputs(temp, temp.resolve("c"), blocked).stage("spec.yaml"));
        try (var files = Files.list(online.directory)) {
            Files.writeString(
                    files.filter(f -> !f.toString().endsWith(".json")).findFirst().orElseThrow(),
                    "changed");
        }
        assertThrows(
                IOException.class,
                () -> new Inputs(temp, temp.resolve("d"), online).stage("spec.yaml"));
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
                                        root,
                                        temp.resolve("stage"),
                                        new Inputs.Cache(temp, List.of(), null, disk))
                                .stage("api.yaml"));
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
