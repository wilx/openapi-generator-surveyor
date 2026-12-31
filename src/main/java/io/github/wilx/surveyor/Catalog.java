package io.github.wilx.surveyor;

import static io.github.wilx.surveyor.FilesEx.*;
import static io.github.wilx.surveyor.Plan.*;
import static io.github.wilx.surveyor.Results.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

final class Catalog {
    static Path probe() throws IOException {
        var job = Files.createTempDirectory("surveyor-probe-");
        Files.createDirectory(job.resolve("input"));
        Files.write(job.resolve("input/probe.yaml"), resource("probe.yaml"));
        return job;
    }

    static void prepare(Runner runner) throws Exception {
        // A missing local snapshot must never silently select a remote snapshot.
        if (runner.build.plugin() && runner.build.version().endsWith("SNAPSHOT"))
            runner.artifacts();
        Path job = probe();
        try {
            runner.resolveRelease(job);
        } catch (DiskSpace.Stop stop) {
            removeTemp(job);
            throw stop;
        }
        removeTemp(job);
        for (var profile : runner.plan.variants().values()) {
            runner.plan.disk.check();
            job = probe();
            try {
                var stage = generate(runner, job, "probe.yaml", profile, false, 300);
                if (!stage.ok()) throw new IOException("Cannot generate sample: " + stage.status());
                var compilation = compile(runner, job, profile, 300);
                if (!compilation.ok())
                    throw new IOException("Cannot compile sample: " + compilation.status());
            } catch (DiskSpace.Stop stop) {
                removeTemp(job);
                throw stop;
            } catch (Exception e) {
                System.err.println("Preparation failed. See " + job + " for logs.");
                throw e;
            }
            removeTemp(job);
        }
        System.out.println("Prepared " + runner.artifacts());
    }

    static String verify(Path generated, Profile profile) throws IOException {
        for (var pair : profile.evidence().entrySet()) {
            Path file = under(generated, pair.getKey());
            if (!Files.isRegularFile(file) || !file.toRealPath().startsWith(generated.toRealPath()))
                return "missing evidence: " + pair.getKey();
            String contents = Files.readString(file);
            for (String text : pair.getValue()) {
                if (!contents.contains(text))
                    return "unverified: expected " + text + " in " + pair.getKey();
            }
        }
        return "verified";
    }

    static Map<String, List<String>> options(String help) {
        Map<String, List<String>> values = new TreeMap<>();
        String option = "";
        for (String line : help.split("\\R")) {
            if (line.matches("\\t[\\w-]+")) {
                option = line.strip();
                values.computeIfAbsent("keys", k -> new ArrayList<>()).add(option);
            } else if (Set.of("library", "serializationLibrary").contains(option)
                    && line.matches("\\s+[\\w-]+ - .*")) {
                values.computeIfAbsent(option, k -> new ArrayList<>())
                        .add(line.strip().split(" ", 2)[0]);
            }
        }
        return values;
    }

    static Run inspect(Runner runner, Path logs) throws Exception {
        var plan = runner.plan;
        var checks = new TreeMap<String, String>();
        var discovery = new TreeMap<String, List<String>>();
        var artifacts = runner.artifacts();
        Path info = probe();
        String tools;
        String version;
        try {
            tools = runner.tools(info);
            version =
                    runner.build.plugin()
                            ? runner.build.version()
                            : runner.inspect(info, "version", "--full");
            if (!runner.build.plugin()) {
                String list = runner.inspect(info, "list", "--include", "all");
                var clients =
                        list.lines()
                                .dropWhile(l -> !l.startsWith("CLIENT generators:"))
                                .skip(1)
                                .takeWhile(l -> l.isBlank() || l.startsWith(" "))
                                .map(String::strip)
                                .filter(l -> l.startsWith("- "))
                                .map(l -> l.split("\\s+")[1])
                                .sorted()
                                .toList();
                discovery.put("clients", clients);
            }
        } finally {
            removeTemp(info);
        }
        for (var variant : plan.variants().entrySet()) {
            plan.disk.check();
            String id = variant.getKey();
            var profile = variant.getValue();
            Path job = probe();
            try {
                var stage =
                        generate(
                                runner,
                                job,
                                "probe.yaml",
                                profile,
                                false,
                                plan.manifest.timeoutSeconds);
                String state =
                        stage.ok()
                                ? verify(job.resolve("generated"), profile)
                                : stage.status().toString();
                if (stage.diagnostics().stream().anyMatch(s -> s.contains("switching back to:")))
                    state = "serializer substituted";
                checks.put(id, state);
                if (!state.equals("verified")) {
                    Files.createDirectories(logs);
                    Files.copy(
                            job.resolve("generate.log"),
                            logs.resolve(id + ".log"),
                            StandardCopyOption.REPLACE_EXISTING);
                }
                if (!runner.build.plugin()) {
                    String help = runner.inspect(job, "config-help", "-g", profile.generator());
                    options(help)
                            .forEach(
                                    (key, values) ->
                                            discovery.put(profile.generator() + "." + key, values));
                } else {
                    String help = runner.pluginOptions(job);
                    discovery.put(
                            profile.generator() + ".keys",
                            options(help).getOrDefault("keys", List.of()));
                }
                System.out.println("Catalog " + id + ": " + state);
            } finally {
                removeTemp(job);
            }
        }
        return new Run(
                1,
                runner.build,
                artifacts,
                plan.manifest.revision,
                plan.catalogHash,
                tools,
                runner.docker ? plan.manifest.image : "local",
                Runner.GENERATOR_HEAP,
                plan.maxYamlCodePoints,
                plan.generators,
                plan.compilers,
                checks,
                discovery,
                version);
    }
}
