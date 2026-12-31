package io.github.wilx.surveyor;

import static io.github.wilx.surveyor.FilesEx.*;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.yaml.snakeyaml.LoaderOptions;

import java.io.*;
import java.nio.file.*;
import java.util.*;

final class Plan {
    static final int DEFAULT_MAX_YAML_CODE_POINTS = 33_554_432;
    static final String IMAGE =
            "maven@sha256:1a352420f7aba21f5ad08df31bab55f74c013fb491f1ae8ab1dd7ff9ed698584";

    // Paths in the manifest are relative to the manifest. CLI paths are relative to the caller.
    static final class Manifest {
        public String root = ".";
        public String revision = "";
        public List<String> include = List.of();
        public List<String> profiles = List.of("restclient-jackson");
        public List<Build> builds =
                List.of(new Build("release", "cli", "7.29.0", null, null, null));
        public Map<String, Settings> overrides = Map.of();
        public List<String> allowHosts = List.of();
        public int generateJobs = 1, compileJobs = 1, timeoutSeconds = 180;
        public int maxYamlCodePoints = DEFAULT_MAX_YAML_CODE_POINTS;
        public boolean container;
        public String image = IMAGE;
    }

    record Settings(Integer timeoutSeconds, Map<String, Object> options) {}

    record Build(
            String id,
            String runner,
            String version,
            String jar,
            String repository,
            String revision) {
        Build {
            name(id);
            if (!Set.of("cli", "plugin").contains(runner))
                throw new IllegalArgumentException("Use cli or plugin");
            if (version != null) name(version);
            if (version == null && jar == null)
                throw new IllegalArgumentException("Missing version for " + id);
            if (jar != null && !runner.equals("cli"))
                throw new IllegalArgumentException("Only CLI accepts jar");
        }

        boolean plugin() {
            return runner.equals("plugin");
        }
    }

    record Profile(
            String generator,
            String library,
            Map<String, Object> options,
            String sourceDir,
            String sources,
            String classes,
            List<String> compile,
            Map<String, List<String>> evidence) {
        Profile {
            name(generator);
            if (library != null) name(library);
            if (options == null) options = Map.of();
            if (compile == null || compile.isEmpty() || evidence == null || evidence.isEmpty())
                throw new IllegalArgumentException("Each profile needs compile and evidence");
            Objects.requireNonNull(sourceDir, "sourceDir");
            Objects.requireNonNull(sources, "sources");
            Objects.requireNonNull(classes, "classes");
        }

        Profile with(Settings settings) {
            if (settings == null || settings.options() == null) return this;
            var merged = new TreeMap<>(options);
            merged.putAll(settings.options());
            return new Profile(
                    generator, library, merged, sourceDir, sources, classes, compile, evidence);
        }
    }

    final DiskSpace disk;
    final Manifest manifest;
    final Path base, root, cache, repo;
    final Map<String, Profile> catalog;
    final String catalogHash;
    final String maven;
    final Path manifestPath, catalogPath;
    final int generators, compilers, maxYamlCodePoints;
    final ObjectMapper inputYaml;

    Plan(Surveyor args) throws IOException {
        disk = args.disk;
        Path file = args.manifest == null ? null : args.manifest.toAbsolutePath().normalize();
        manifestPath = file;
        catalogPath = args.catalog == null ? null : args.catalog.toAbsolutePath().normalize();
        base = file == null ? Path.of("").toAbsolutePath() : file.getParent();
        manifest =
                file == null
                        ? new Manifest()
                        : YAML.readValue(Files.readAllBytes(file), Manifest.class);
        root =
                (args.root == null ? base.resolve(manifest.root) : args.root)
                        .toAbsolutePath()
                        .normalize();
        cache = args.cache.toAbsolutePath().normalize();
        repo = args.repo.toAbsolutePath().normalize();
        maven = args.maven;
        if (!args.inputs.isEmpty()) manifest.include = args.inputs;
        if (args.container != null) manifest.container = args.container;
        generators =
                positive(args.generateJobs == null ? manifest.generateJobs : args.generateJobs);
        compilers = positive(args.compileJobs == null ? manifest.compileJobs : args.compileJobs);
        positive(manifest.timeoutSeconds);
        maxYamlCodePoints =
                args.maxYamlCodePoints == null ? manifest.maxYamlCodePoints : args.maxYamlCodePoints;
        if (maxYamlCodePoints < 1)
            throw new IllegalArgumentException("maxYamlCodePoints must be positive");
        var loader = new LoaderOptions();
        loader.setCodePointLimit(maxYamlCodePoints);
        inputYaml = yaml(loader);
        byte[] bytes =
                args.catalog == null ? resource("catalog.yaml") : Files.readAllBytes(args.catalog);
        catalogHash = hash(bytes);
        catalog = YAML.readValue(bytes, new TypeReference<LinkedHashMap<String, Profile>>() {});
        if (manifest.builds.isEmpty() || manifest.profiles.isEmpty())
            throw new IllegalArgumentException("Specify builds and profiles");
        var seen = new HashSet<String>();
        for (Build b : manifest.builds)
            if (!seen.add(b.id)) throw new IllegalArgumentException("Repeated build " + b.id);
        seen.clear();
        for (String id : manifest.profiles) {
            if (!seen.add(name(id)) || !catalog.containsKey(id))
                throw new IllegalArgumentException("Unknown or repeated profile " + id);
        }
    }

    String variant(String id, Profile effective) throws IOException {
        return catalog.get(id).equals(effective)
                ? id
                : id + "-" + fingerprint(effective).substring(0, 12);
    }

    Map<String, Profile> variants() throws IOException {
        var variants = new LinkedHashMap<String, Profile>();
        for (String id : manifest.profiles) {
            Profile profile = catalog.get(id);
            variants.put(id, profile);
            for (Settings overrides : manifest.overrides.values()) {
                var effective = profile.with(overrides);
                variants.put(variant(id, effective), effective);
            }
        }
        return variants;
    }

    String rerunCommand(Path dir) {
        List<String> args =
                new ArrayList<>(
                        List.of(
                                "surveyor",
                                "rerun",
                                "--out",
                                dir.getParent().toString(),
                                "--build",
                                dir.getFileName().toString(),
                                "--root",
                                root.toString(),
                                "--cache",
                                cache.toString(),
                                "--repo",
                                repo.toString(),
                                "--maven",
                                maven,
                                "--max-yaml-code-points",
                                Integer.toString(maxYamlCodePoints),
                                manifest.container ? "--container" : "--no-container"));
        if (manifestPath != null) args.addAll(List.of("--manifest", manifestPath.toString()));
        if (catalogPath != null) args.addAll(List.of("--catalog", catalogPath.toString()));
        return args.stream()
                .map(s -> s.matches("[A-Za-z0-9_./-]+") ? s : "'" + s.replace("'", "'\\''") + "'")
                .collect(java.util.stream.Collectors.joining(" "));
    }

    static int positive(int n) {
        if (n < 1)
            throw new IllegalArgumentException("Worker limits and timeouts must be positive");
        return n;
    }

    int timeout(String input) {
        Settings s = manifest.overrides.get(input);
        return positive(
                s != null && s.timeoutSeconds != null ? s.timeoutSeconds : manifest.timeoutSeconds);
    }
}
