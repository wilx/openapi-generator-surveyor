package io.github.wilx.surveyor;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import org.yaml.snakeyaml.LoaderOptions;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;

final class FilesEx {
    static final ObjectMapper JSON =
            JsonMapper.builder().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    static final ObjectMapper YAML = yaml(new LoaderOptions());

    static ObjectMapper yaml(LoaderOptions loader) {
        return new ObjectMapper(
                        YAMLFactory.builder()
                                .loaderOptions(loader)
                                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                                .build())
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    private FilesEx() {}

    static byte[] resource(String name) throws IOException {
        try (var stream = FilesEx.class.getResourceAsStream("/" + name)) {
            return Objects.requireNonNull(stream, name).readAllBytes();
        }
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    static String hash(byte[] bytes) {
        return HexFormat.of().formatHex(digest().digest(bytes));
    }

    static String fingerprint(Object value) throws IOException {
        return hash(JSON.writeValueAsBytes(value));
    }

    static String hash(Path file) throws IOException {
        var md = digest();
        try (var stream = new DigestInputStream(Files.newInputStream(file), md)) {
            stream.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(md.digest());
    }

    static void save(Path path, Object data) throws IOException {
        Files.createDirectories(path.getParent());
        var temp = Files.createTempFile(path.getParent(), ".writing-", ".tmp");
        Files.write(temp, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(data));
        Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    static Path under(Path base, String relative) throws IOException {
        Path resolved = base.resolve(relative).normalize();
        if (!resolved.startsWith(base) || Path.of(relative).isAbsolute()) {
            throw new IOException("Path outside input root: " + relative);
        }
        return resolved;
    }

    static String name(String value) {
        if (value == null || !value.matches("[a-zA-Z0-9][a-zA-Z0-9._-]*"))
            throw new IllegalArgumentException("Invalid identifier: " + value);
        return value;
    }

    static void removeTemp(Path dir) throws IOException {
        Files.walkFileTree(
                dir,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                            throws IOException {
                        Files.delete(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path subdir, IOException error)
                            throws IOException {
                        if (error != null) throw error;
                        Files.delete(subdir);
                        return FileVisitResult.CONTINUE;
                    }
                });
    }
}
