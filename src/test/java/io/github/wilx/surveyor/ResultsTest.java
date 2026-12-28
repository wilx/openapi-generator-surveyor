package io.github.wilx.surveyor;

import static io.github.wilx.surveyor.Results.*;
import static io.github.wilx.surveyor.Results.Status.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;

class ResultsTest {
    @TempDir Path temp;
    final Stage pass = new Stage(PASS, 0, 3, List.of());
    final Attempt good = new Attempt("default", pass, pass);
    final Attempt duplicate =
            new Attempt("default", pass, Stage.error(COMPILER, "duplicate method"));

    @Test
    void distinguishesRegressionsEvenWhenTotalsMatch() {
        var changed = new Attempt("default", pass, Stage.error(COMPILER, "incompatible types"));
        assertEquals("fixed", diff("orders", "default", duplicate, good, true).change());
        assertEquals("regression", diff("billing", "default", good, duplicate, true).change());
        assertEquals("unchanged", diff("inventory", "default", good, good, true).change());
        var shipping = diff("shipping", "default", duplicate, changed, true);
        assertEquals("diagnostics changed", shipping.change());
        assertEquals(
                Map.of("compilation duplicate method", -1, "compilation incompatible types", 1),
                shipping.diagnosticDeltas());
    }

    @Test
    void doesNotFlagUnrelatedInputsOrInfrastructureAsRegressions() {
        var blocked = new Attempt("default", pass, Stage.error(DEPENDENCY, "offline"));
        assertEquals("blocked", diff("a", "default", good, blocked, true).change());
        assertEquals("unmatched", diff("a", "default", good, null, true).change());
        assertEquals(
                "inputs or environment changed",
                diff("a", "default", good, duplicate, false).change());
    }

    @Test
    void includesPersistentDiagnosticsAndBothStages() {
        var same = diff("shipping", "default", duplicate, duplicate, true);
        assertEquals(new Outcomes(PASS, COMPILER), same.stagesBefore());
        assertEquals(same.stagesBefore(), same.stagesAfter());
        assertEquals(Map.of("compilation duplicate method", 1), same.persistentDiagnostics());
        assertTrue(same.diagnosticDeltas().isEmpty());
    }

    @Test
    void ignoresLineMovementButKeepsSymbol() {
        String one =
                normalize("[ERROR] /tmp/old/generated/src/Model.java:[1,3] cannot find symbol Foo");
        assertEquals(
                one,
                normalize(
                        "[ERROR] /tmp/new/generated/src/Model.java:[15,7] cannot find symbol Foo"));
        assertNotEquals(
                one,
                normalize(
                        "[ERROR] /tmp/new/generated/src/Model.java:[15,7] cannot find symbol Bar"));
    }

    @Test
    void classifiesFailuresAndEmptyOutput() throws Exception {
        assertEquals(MEMORY, classify("java.lang.OutOfMemoryError: Java heap space", true));
        assertEquals(
                VALIDATION, classify("org.openapitools.codegen.SpecValidationException", true));
        assertEquals(INVALID_POM, classify("Non-parseable POM", false));
        assertEquals(DEPENDENCY, classify("Could not resolve dependencies", false));
        assertEquals(COMPILER, classify("COMPILATION ERROR", false));
        var file = Files.writeString(temp.resolve("log"), "");
        assertEquals(EMPTY, stage(new Runner.Exit(0, 20, false), file, false, false).status());
        assertEquals(TIMEOUT, stage(new Runner.Exit(-1, 15, true), file, true, true).status());
    }

    @Test
    void extractsAvailableLibraryAndSerializerOptions() {
        var options =
                Catalog.options(
                        "\tlibrary\n\t    Libraries\n\t        restclient - Spring\n"
                                + "\tserializationLibrary\n\t        jackson - JSON\n");
        assertEquals(List.of("restclient"), options.get("library"));
        assertEquals(List.of("jackson"), options.get("serializationLibrary"));
    }

    @Test
    void detectsSubstitutionsByEvidence() throws Exception {
        var profile =
                new Plan.Profile(
                        "java",
                        "restclient",
                        Map.of(),
                        "src",
                        "*.java",
                        "*.class",
                        List.of("mvn", "compile"),
                        Map.of("Client.java", List.of("Jackson")));
        Files.writeString(temp.resolve("Client.java"), "Gson");
        assertNotEquals("verified", Catalog.verify(temp, profile));
        Files.writeString(temp.resolve("Client.java"), "Jackson");
        assertEquals("verified", Catalog.verify(temp, profile));
    }

    @Test
    void twoSnapshotsWithIdenticalVersionsHaveSeparateIdentities() throws Exception {
        Surveyor opts = new Surveyor();
        opts.repo = temp;
        var runner =
                new Runner(
                        new Plan(opts),
                        new Plan.Build("local", "plugin", "1-SNAPSHOT", null, null, null),
                        false);
        for (String id :
                List.of(
                        "openapi-generator-maven-plugin",
                        "openapi-generator",
                        "openapi-generator-core",
                        "openapi-generator-project")) {
            Path folder =
                    Files.createDirectories(temp.resolve("org/openapitools/" + id + "/1-SNAPSHOT"));
            Files.writeString(folder.resolve(id + "-1-SNAPSHOT.pom"), "project");
            Files.writeString(folder.resolve(id + "-1-SNAPSHOT.jar"), "a");
        }
        var previous = runner.artifacts();
        Files.writeString(
                temp.resolve(
                        "org/openapitools/openapi-generator/1-SNAPSHOT/openapi-generator-1-SNAPSHOT.jar"),
                "b");
        assertNotEquals(previous, runner.artifacts());
    }
}
