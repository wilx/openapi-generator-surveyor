package io.github.wilx.surveyor;

import static io.github.wilx.surveyor.FilesEx.*;
import static io.github.wilx.surveyor.Plan.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

class Runner {
    record Exit(int code, long millis, boolean timeout) {}

    static final String GENERATOR_HEAP = "-Xmx16g";

    final Plan plan;
    final Build build;
    final Path repository;
    final Path jar;
    final boolean docker;
    private final boolean preparing;
    private final List<String> generatorJvmOptions;

    Runner(Plan plan, Build build, boolean preparing) {
        this.plan = plan;
        this.build = build;
        this.preparing = preparing;
        generatorJvmOptions =
                List.of(GENERATOR_HEAP, "-DmaxYamlCodePoints=" + plan.maxYamlCodePoints);
        docker = plan.manifest.container && !preparing;
        repository =
                build.repository() == null
                        ? plan.repo
                        : plan.base.resolve(build.repository()).normalize();
        jar =
                build.jar() == null
                        ? artifact("openapi-generator-cli", "jar")
                        : plan.base.resolve(build.jar()).normalize();
    }

    private Path artifact(String name, String ext) {
        return repository
                .resolve("org/openapitools")
                .resolve(name)
                .resolve(build.version())
                .resolve(name + "-" + build.version() + "." + ext);
    }

    Map<String, String> artifacts() throws IOException {
        var fingerprints = new TreeMap<String, String>();
        if (build.plugin()) {
            for (String id :
                    List.of(
                            "openapi-generator-maven-plugin",
                            "openapi-generator",
                            "openapi-generator-core",
                            "openapi-generator-project")) {
                fingerprints.put(id + ".pom", hash(artifact(id, "pom")));
                if (!id.endsWith("-project"))
                    fingerprints.put(id + ".jar", hash(artifact(id, "jar")));
            }
        } else {
            fingerprints.put("cli.jar", hash(jar));
        }
        return fingerprints;
    }

    private static String xml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static final String POM =
            """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <groupId>io.github.wilx</groupId><artifactId>probe</artifactId><version>1</version>
              <packaging>pom</packaging>
              %s
            </project>
            """;

    void resolveRelease(Path job) throws Exception {
        Files.createDirectories(repository);
        if (build.plugin() || build.jar() != null || Files.exists(jar)) return;
        if (build.version().endsWith("SNAPSHOT"))
            throw new IOException("Install the local CLI first: " + jar);
        Files.writeString(job.resolve("pom.xml"), POM.formatted(""));
        Path log = job.resolve("resolve.log");
        var exit =
                execute(
                        job,
                        List.of(
                                "mvn",
                                "org.apache.maven.plugins:maven-dependency-plugin:3.8.1:get",
                                "-Dtransitive=false",
                                "-Dartifact=org.openapitools:openapi-generator-cli:"
                                        + build.version()),
                        false,
                        false,
                        log,
                        300);
        if (exit.code != 0) throw new IOException("Failed to resolve release CLI. See " + log);
    }

    private String cliJar() {
        return docker ? "/generator.jar" : jar.toString();
    }

    Exit generate(Path job, String entry, Profile profile, boolean retry, Path log, int timeout)
            throws Exception {
        String base = docker ? "/job" : job.toString();
        String input = base + "/input/" + entry;
        String output = base + "/generated";
        String config = base + "/options.json";
        save(job.resolve("options.json"), Map.of("additionalProperties", profile.options()));
        List<String> cmd;
        if (build.plugin()) {
            String body =
                    """
                    <build><plugins><plugin>
                      <groupId>org.openapitools</groupId>
                      <artifactId>openapi-generator-maven-plugin</artifactId>
                      <version>%s</version>
                      <configuration>
                        <inputSpec>%s</inputSpec><output>%s</output>
                        <generatorName>%s</generatorName>%s
                        <configurationFile>%s</configurationFile>
                        <skipValidateSpec>%s</skipValidateSpec>
                        <skipIfSpecIsUnchanged>false</skipIfSpecIsUnchanged>
                        <addCompileSourceRoot>false</addCompileSourceRoot>
                      </configuration>
                    </plugin></plugins></build>
                    """
                            .formatted(
                                    build.version(),
                                    xml(input),
                                    xml(output),
                                    profile.generator(),
                                    profile.library() == null
                                            ? ""
                                            : "<library>" + profile.library() + "</library>",
                                    xml(config),
                                    retry);
            Files.writeString(job.resolve("pom.xml"), POM.formatted(body));
            cmd =
                    List.of(
                            "mvn",
                            "-e",
                            "org.openapitools:openapi-generator-maven-plugin:"
                                    + build.version()
                                    + ":generate");
        } else {
            cmd =
                    new ArrayList<>(
                            List.of(
                                    "java",
                                    "-jar",
                                    cliJar(),
                                    "generate",
                                    "-i",
                                    input,
                                    "-o",
                                    output,
                                    "-g",
                                    profile.generator(),
                                    "-c",
                                    config));
            if (profile.library() != null) cmd.addAll(List.of("--library", profile.library()));
            if (retry) cmd.add("--skip-validate-spec");
        }
        return execute(job, cmd, true, false, log, timeout);
    }

    Exit compile(Path job, Profile profile, Path log, int timeout) throws Exception {
        return execute(job, profile.compile(), false, true, log, timeout);
    }

    String pluginOptions(Path job) throws Exception {
        var log = job.resolve("help.log");
        var exit =
                execute(
                        job,
                        List.of(
                                "mvn",
                                "-Dcodegen.configHelp=true",
                                "org.openapitools:openapi-generator-maven-plugin:"
                                        + build.version()
                                        + ":generate"),
                        true,
                        false,
                        log,
                        90);
        return exit.code == 0 ? Files.readString(log) : "";
    }

    String inspect(Path job, String... args) throws Exception {
        var log = job.resolve("inspect.log");
        var cmd = new ArrayList<>(List.of("java", "-jar", cliJar()));
        cmd.addAll(List.of(args));
        var exit = execute(job, cmd, true, false, log, 90);
        if (exit.code != 0)
            throw new IOException("Generator metadata failed: " + Files.readString(log));
        return Files.readString(log).strip();
    }

    String tools(Path job) throws Exception {
        var log = job.resolve("tools.log");
        var exit = execute(job, List.of("mvn", "--version"), false, false, log, 60);
        if (exit.code != 0) throw new IOException("Maven unavailable: " + Files.readString(log));
        return Files.readAllLines(log).stream()
                .filter(l -> l.contains("Apache Maven") || l.contains("Java version"))
                .map(l -> l.replaceFirst(", runtime:.*", ""))
                .collect(Collectors.joining("\n"));
    }

    ProcessBuilder processBuilder(
            Path job,
            List<String> command,
            boolean generator,
            boolean compile,
            Path log,
            String containerName)
            throws IOException {
        var cmd = new ArrayList<String>();
        boolean maven = command.get(0).equals("mvn");
        String mavenOpts = maven && generator ? String.join(" ", generatorJvmOptions) : "";
        Path cwd = compile ? job.resolve("generated") : job;
        if (compile
                && (Files.isSymbolicLink(cwd) || !cwd.toRealPath().startsWith(job.toRealPath())))
            throw new IOException("Unexpected project location: " + cwd);
        if (docker) {
            String user =
                    Files.getAttribute(job, "unix:uid") + ":" + Files.getAttribute(job, "unix:gid");
            cmd.addAll(
                    List.of(
                            "docker",
                            "run",
                            "--rm",
                            "--init",
                            "--pull=never",
                            "--name",
                            containerName,
                            "--network=none",
                            "--user",
                            user,
                            "--read-only",
                            "--cap-drop=ALL",
                            "--security-opt=no-new-privileges",
                            "--tmpfs",
                            "/tmp:rw,nosuid,nodev,size=1g",
                            "--pids-limit",
                            "512",
                            "--tmpfs",
                            "/run/jansi:rw,exec,nosuid,nodev,mode=1777,size=8m",
                            "-e",
                            "HOME=/tmp",
                            "-e",
                            "MAVEN_CONFIG=/tmp/maven",
                            "-e",
                            "MAVEN_OPTS=-Duser.home=/tmp -Djansi.tmpdir=/run/jansi"
                                    + (mavenOpts.isEmpty() ? "" : " " + mavenOpts),
                            "-v",
                            repository + ":/m2:ro",
                            "-w",
                            compile ? "/job/generated" : "/job"));
            if (compile) {
                cmd.addAll(List.of("-v", cwd + ":/job/generated:rw"));
            } else {
                cmd.addAll(List.of("-v", job + ":/job:rw"));
                Path inputs = job.resolve("input");
                if (Files.exists(inputs)) cmd.addAll(List.of("-v", inputs + ":/job/input:ro"));
                if (generator && !build.plugin())
                    cmd.addAll(List.of("-v", jar + ":/generator.jar:ro"));
            }
            cmd.addAll(List.of("--entrypoint", command.get(0), plan.manifest.image));
        } else {
            cmd.add(
                    maven
                            ? plan.maven
                            : command.get(0).equals("java")
                                    ? Path.of(System.getProperty("java.home"), "bin", "java")
                                            .toString()
                                    : command.get(0));
        }
        if (maven) {
            cmd.addAll(
                    List.of(
                            "-B",
                            "-ntp",
                            "-Dstyle.color=never",
                            "-Dmaven.repo.local=" + (docker ? "/m2" : repository)));
            if (!preparing) cmd.add("-o");
            else cmd.add("-nsu");
        } else if (generator) {
            cmd.addAll(generatorJvmOptions);
        }
        cmd.addAll(command.subList(1, command.size()));
        var pb =
                new ProcessBuilder(cmd)
                        .directory(cwd.toFile())
                        .redirectErrorStream(true)
                        .redirectOutput(log.toFile());
        for (String key :
                List.of(
                        "_JAVA_OPTIONS",
                        "JAVA_TOOL_OPTIONS",
                        "JDK_JAVA_OPTIONS",
                        "MAVEN_ARGS",
                        "MAVEN_OPTS",
                        "MAVEN_PROJECTBASEDIR")) pb.environment().remove(key);
        if (!docker && !mavenOpts.isEmpty()) pb.environment().put("MAVEN_OPTS", mavenOpts);
        return pb;
    }

    Exit execute(
            Path job,
            List<String> command,
            boolean generator,
            boolean compile,
            Path log,
            int timeout)
            throws IOException, InterruptedException {
        String containerName = "surveyor-" + UUID.randomUUID();
        var pb = processBuilder(job, command, generator, compile, log, containerName);
        plan.disk.check();
        long start = System.nanoTime();
        Process process = pb.start();
        boolean finished = false;
        try {
            long deadline = start + TimeUnit.SECONDS.toNanos(timeout);
            while (true) {
                long remaining = deadline - System.nanoTime();
                finished =
                        process.waitFor(
                                Math.min(remaining, DiskSpace.INTERVAL), TimeUnit.NANOSECONDS);
                plan.disk.check();
                if (finished || System.nanoTime() >= deadline) break;
            }
            return new Exit(
                    finished ? process.exitValue() : -1,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
                    !finished);
        } finally {
            if (!finished) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                if (docker) {
                    var stop =
                            new ProcessBuilder("docker", "rm", "-f", containerName)
                                    .redirectErrorStream(true)
                                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                                    .start();
                    if (!stop.waitFor(15, TimeUnit.SECONDS)) stop.destroyForcibly();
                }
            }
        }
    }
}
