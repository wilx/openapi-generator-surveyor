package io.github.wilx.surveyor;

import static io.github.wilx.surveyor.FilesEx.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;

final class Inputs {
    record Selection(Set<String> files, Map<String, String> skipped) {}

    record Snapshot(String entry, Map<String, String> contents, Map<String, String> remotes) {}

    static boolean matches(String glob, Path path) {
        // A recursive wildcard also matches zero directories (including in a fixed prefix).
        String expanded = glob.replace("**/", "{**/,}");
        return path.getFileSystem().getPathMatcher("glob:" + expanded).matches(path);
    }

    static Selection discover(Plan plan) throws IOException {
        Path root = plan.root;
        DiskSpace disk = plan.disk;
        if (!Files.isDirectory(root)) throw new IOException("Missing input root " + root);
        Set<String> files = new TreeSet<>();
        Map<String, String> skipped = new TreeMap<>();
        for (String pattern : plan.manifest.include) {
            disk.poll();
            if (Path.of(pattern).isAbsolute())
                pattern = root.relativize(Path.of(pattern)).toString();
            Path target = under(root, pattern);
            boolean directory = Files.isDirectory(target);
            boolean glob =
                    !Files.isRegularFile(target)
                            && pattern.chars().anyMatch(c -> "*?{[".indexOf(c) >= 0);
            if (!directory && !glob) {
                files.add(root.relativize(target).toString());
                continue;
            }
            int matched = 0;
            try (var tree = Files.walk(directory ? target : root)) {
                var paths = tree.iterator();
                while (paths.hasNext()) {
                    disk.poll();
                    Path path = paths.next();
                    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
                    Path rel = root.relativize(path);
                    String key = rel.toString();
                    if (glob && !matches(pattern, rel)) continue;
                    if (directory && !key.toLowerCase(Locale.ROOT).matches(".*\\.(ya?ml|json)"))
                        continue;
                    matched++;
                    // Explicit patterns identify entry points, including malformed ones.
                    if (directory) {
                        try {
                            var doc = plan.inputYaml.readTree(Files.readAllBytes(path));
                            if (doc == null || (!doc.has("swagger") && !doc.has("openapi"))) {
                                skipped.put(key, "No top-level openapi or swagger field");
                                continue;
                            }
                        } catch (IOException e) {
                            skipped.put(key, "Unreadable document: " + e.getMessage());
                            continue;
                        }
                    }
                    files.add(key);
                }
            }
            if (matched == 0) skipped.put(pattern, "No matches");
        }
        files.forEach(skipped::remove);
        return new Selection(files, skipped);
    }

    @FunctionalInterface
    interface Fetch {
        byte[] get(URI uri) throws IOException;
    }

    static byte[] download(URI uri) throws IOException {
        var client =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(15))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60)).GET().build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                if (response.statusCode() != 200)
                    throw new IOException("HTTP " + response.statusCode() + " fetching " + uri);
                byte[] data = body.readNBytes(32 * 1024 * 1024 + 1);
                if (data.length > 32 * 1024 * 1024)
                    throw new IOException("Remote schema exceeds 32 MiB");
                return data;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        }
    }

    // Only the explicit prepare step can populate the cache. Generation always uses the frozen
    // tree.
    static final class Cache {
        final Path directory;
        final List<String> hosts;
        final Fetch fetch;
        final DiskSpace disk;

        Cache(Path directory, List<String> hosts, Fetch fetch, DiskSpace disk) {
            this.disk = disk;
            this.directory = directory;
            this.hosts = hosts;
            this.fetch = fetch;
        }

        synchronized byte[] load(URI uri, String key) throws IOException {
            if (!"https".equals(uri.getScheme())
                    || uri.getRawUserInfo() != null
                    || uri.getHost() == null
                    || !hosts.contains(uri.getHost())
                    || (uri.getPort() != -1 && uri.getPort() != 443))
                throw new IOException("Unapproved schema URL: " + uri);
            Path file = directory.resolve(key);
            Path lock = directory.resolve(key + ".json");
            if (Files.exists(lock)) {
                JsonNode meta = JSON.readTree(Files.readAllBytes(lock));
                byte[] bytes = Files.readAllBytes(file);
                if (!meta.path("url").asText().equals(uri.toString())
                        || !meta.path("sha256").asText().equals(hash(bytes)))
                    throw new IOException("Schema cache mismatch: " + uri);
                return bytes;
            }
            if (fetch == null)
                throw new IOException("Schema not cached: " + uri + " (run prepare)");
            disk.check();
            byte[] bytes = fetch.get(uri);
            disk.check();
            Files.createDirectories(directory);
            Files.write(file, bytes, StandardOpenOption.CREATE_NEW);
            save(lock, Map.of("url", uri.toString(), "sha256", hash(bytes)));
            return bytes;
        }
    }

    private final Path root, stage;
    private final Cache cache;
    private final ObjectMapper inputYaml;
    private final Map<String, String> contents = new TreeMap<>(), remotes = new TreeMap<>();
    private final Map<URI, Path> seen = new HashMap<>();

    Inputs(Plan plan, Path stage, Cache cache) throws IOException {
        this.root = plan.root.toRealPath();
        this.inputYaml = plan.inputYaml;
        this.stage = stage;
        this.cache = cache;
    }

    Snapshot stage(String entry) throws IOException {
        Path path = copy(under(root, entry).toUri());
        return new Snapshot(stage.relativize(path).toString(), contents, remotes);
    }

    private Path copy(URI uri) throws IOException {
        cache.disk.poll();
        if (seen.containsKey(uri)) return seen.get(uri);
        if (seen.size() >= 4096) throw new IOException("Reference graph exceeds 4096 documents");
        boolean local = "file".equals(uri.getScheme());
        byte[] bytes;
        Path target;
        if (local) {
            Path file = Path.of(uri).normalize();
            if (!file.startsWith(root) || !file.toRealPath().startsWith(root))
                throw new IOException("Reference outside input root: " + file);
            bytes = Files.readAllBytes(file);
            target = stage.resolve("files").resolve(root.relativize(file));
            contents.put(root.relativize(file).toString(), hash(bytes));
        } else {
            String key = hash(uri.toString().getBytes(StandardCharsets.UTF_8));
            bytes = cache.load(uri, key);
            target = stage.resolve("remote").resolve(key + ".yaml");
            remotes.put(uri.toString(), hash(bytes));
        }
        seen.put(uri, target);
        Files.createDirectories(target.getParent());
        JsonNode node;
        try {
            node = inputYaml.readTree(bytes);
        } catch (IOException e) {
            // Let the generator diagnose malformed entry documents, without treating them as
            // successful parses.
            if (!local) throw new IOException("Unreadable schema: " + uri, e);
            Files.write(target, bytes);
            return target;
        }
        boolean changed = node != null && rewrite(node, uri, target);
        cache.disk.poll();
        Files.write(target, changed ? JSON.writeValueAsBytes(node) : bytes);
        return target;
    }

    private boolean rewrite(JsonNode node, URI base, Path target) throws IOException {
        boolean changed = false;
        if (node instanceof ObjectNode object && object.path("$ref").isTextual()) {
            String ref = object.path("$ref").textValue();
            int split = ref.indexOf('#');
            String resource = split == -1 ? ref : ref.substring(0, split);
            if (!resource.isEmpty()) {
                URI child = base.resolve(resource).normalize();
                if (("file".equals(base.getScheme()) && resource.startsWith("/"))
                        || "file".equals(URI.create(resource).getScheme()))
                    throw new IOException("Absolute file reference is not portable: " + resource);
                Path linked = copy(child);
                if (!"file".equals(base.getScheme()) || !"file".equals(child.getScheme())) {
                    String local =
                            target.getParent().relativize(linked).toString().replace('\\', '/');
                    object.put("$ref", "./" + local + (split == -1 ? "" : ref.substring(split)));
                    changed = true;
                }
            }
        }
        for (JsonNode child : node)
            if (child.isContainerNode()) changed |= rewrite(child, base, target);
        return changed;
    }
}
