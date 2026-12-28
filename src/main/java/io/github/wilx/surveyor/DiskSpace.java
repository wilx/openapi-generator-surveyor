package io.github.wilx.surveyor;

import java.io.IOException;
import java.nio.file.*;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** One stop signal for the whole command, including all its workers and builds. */
final class DiskSpace {
    static final long MINIMUM = 1L << 30;
    static final long INTERVAL = TimeUnit.SECONDS.toNanos(1);

    @FunctionalInterface
    interface Probe {
        long usableBytes(Path path) throws IOException;
    }

    // Keep this separate from IOExceptions that are converted to per-case failures.
    static final class Stop extends RuntimeException {
        Stop(String message) {
            super(message);
        }
    }

    private final Set<Path> destinations = new LinkedHashSet<>();
    private final Probe probe;
    private String failure;
    private long checkedAt;

    DiskSpace() {
        this(DiskSpace::usableBytes);
    }

    DiskSpace(Probe probe) {
        this.probe = probe;
    }

    private static long usableBytes(Path path) throws IOException {
        // A new run must be checked before its output directories are created.
        for (Path p = path; p != null; p = p.getParent()) {
            try {
                return Files.getFileStore(p).getUsableSpace();
            } catch (NoSuchFileException missing) {
                if (p.getParent() == null) throw missing;
            }
        }
        throw new IOException("No existing ancestor");
    }

    // Register the selected destinations before starting workers.
    void watch(Path path) {
        destinations.add(path.toAbsolutePath().normalize());
    }

    synchronized void check() {
        if (failure != null) throw new Stop(failure);
        for (var path : destinations) {
            try {
                long bytes = probe.usableBytes(path);
                if (bytes < MINIMUM) {
                    failure =
                            "Low disk space at "
                                    + path
                                    + " ("
                                    + bytes
                                    + " usable bytes, minimum 1 GiB). Free space before retrying.";
                }
            } catch (IOException e) {
                failure =
                        "Cannot check usable disk space at " + path + " (" + e.getMessage() + ").";
            }
            // Cleaning up one worker's files must not let another worker restart.
            if (failure != null) throw new Stop(failure);
        }
        checkedAt = System.nanoTime();
    }

    // Avoid a filesystem query for every file during inventory and report scans.
    synchronized void poll() {
        if (failure != null || System.nanoTime() - checkedAt >= INTERVAL) check();
    }
}
