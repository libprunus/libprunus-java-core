package org.libprunus.buildguard.archive;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.gradle.api.Project;
import org.gradle.api.provider.Provider;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;

public final class ArchiveFormatViews {
    private ArchiveFormatViews() {}

    public static Provider<Owner> owner(Project project) {
        return project.getGradle()
                .getSharedServices()
                .registerIfAbsent("guardArchiveOwner", Owner.class, ignored -> {});
    }

    public abstract static class Owner implements BuildService<BuildServiceParameters.None>, AutoCloseable {
        private static final int CENTRAL_DIRECTORY_HEADER_BYTES = 46;
        private final Map<String, Archive> byContent = new HashMap<>();

        public Registration registerOutput(Path source, String role) throws IOException {
            long size = Files.size(source);
            int maximumEntries = (int) Math.min(Integer.MAX_VALUE, size / CENTRAL_DIRECTORY_HEADER_BYTES);
            return register(source, role, size, maximumEntries);
        }

        public synchronized Registration register(Path source, String role, long maximumBytes, int maximumEntries)
                throws IOException {
            var path = source.toRealPath();
            var before = Files.readAttributes(path, BasicFileAttributes.class);
            if (role.isBlank() || !before.isRegularFile() || before.size() > maximumBytes || maximumEntries < 0) {
                throw new IOException("Archive origin, role or bound is invalid");
            }
            var copy = Files.createTempFile("guard-archive-", ".zip");
            boolean retained = false;
            try {
                var digest = sha256();
                try (var input = new DigestInputStream(Files.newInputStream(path), digest);
                        var output = Files.newOutputStream(copy)) {
                    var buffer = new byte[8192];
                    long copied = 0;
                    for (int count; (count = input.read(buffer)) != -1; ) {
                        copied += count;
                        if (copied > maximumBytes) {
                            throw new IOException("Archive exceeds its configured byte bound");
                        }
                        output.write(buffer, 0, count);
                    }
                }
                var after = Files.readAttributes(path, BasicFileAttributes.class);
                if (before.size() != after.size()
                        || !before.lastModifiedTime().equals(after.lastModifiedTime())
                        || !Objects.equals(before.fileKey(), after.fileKey())
                        || Files.mismatch(path, copy) != -1) {
                    throw new IOException("Archive changed while it was indexed");
                }
                var fingerprint = HexFormat.of().formatHex(digest.digest());
                var archive = byContent.get(fingerprint);
                if (archive == null) {
                    archive = new Archive(copy, maximumEntries);
                    byContent.put(fingerprint, archive);
                    retained = true;
                } else if (archive.count > maximumEntries) {
                    throw new IOException("Archive exceeds its configured entry bound");
                }
                return new Registration(path, role, fingerprint, archive);
            } finally {
                if (!retained) {
                    Files.deleteIfExists(copy);
                }
            }
        }

        private static MessageDigest sha256() {
            try {
                return MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException failure) {
                throw new IllegalStateException(failure);
            }
        }

        @Override
        public synchronized void close() throws IOException {
            IOException failures = new IOException("Cannot release archive snapshots");
            for (var archive : byContent.values()) {
                try {
                    archive.release();
                } catch (IOException failure) {
                    failures.addSuppressed(failure);
                }
            }
            byContent.clear();
            if (failures.getSuppressed().length != 0) {
                throw failures;
            }
        }
    }

    public record Registration(Path source, String role, String fingerprint, Archive archive) {}

    public static final class Archive {
        private final Path snapshot;
        private final ZipFile zip;
        private final int count;
        private final Map<String, ZipEntry> entries;

        private Archive(Path snapshot, int maximumEntries) throws IOException {
            this.snapshot = snapshot;
            zip = new ZipFile(snapshot.toFile());
            try {
                count = zip.size();
                if (count > maximumEntries) {
                    throw new IOException("Archive exceeds its configured entry bound");
                }
                var indexed = new HashMap<String, ZipEntry>();
                var all = zip.entries();
                while (all.hasMoreElements()) {
                    var entry = all.nextElement();
                    String name = entry.getName();
                    String key = entry.isDirectory() ? name.substring(0, name.length() - 1) : name;
                    var path = Path.of(key);
                    if (key.isBlank()
                            || key.contains("\\")
                            || path.isAbsolute()
                            || path.startsWith("..")
                            || !path.normalize().toString().equals(key)
                            || indexed.putIfAbsent(key, entry) != null) {
                        throw new IOException("Invalid or ambiguous archive entry");
                    }
                }
                entries = Map.copyOf(indexed);
            } catch (IOException | RuntimeException invalid) {
                zip.close();
                throw invalid;
            }
        }

        public Set<String> names() {
            return entries.keySet();
        }

        public OptionalLong fileSize(String name) {
            var entry = entries.get(name);
            return entry == null || entry.isDirectory() ? OptionalLong.empty() : OptionalLong.of(entry.getSize());
        }

        public ByteBuffer read(String name, int maximumBytes) throws IOException {
            var entry = entries.get(name);
            if (entry == null || entry.isDirectory() || entry.getSize() < 0 || entry.getSize() > maximumBytes) {
                throw new IOException("Missing or oversized required archive entry");
            }
            try (var input = zip.getInputStream(entry)) {
                var bytes = input.readNBytes(Math.toIntExact(entry.getSize()));
                var crc = new CRC32();
                crc.update(bytes);
                boolean extra = input.read() != -1;
                if (extra && bytes.length == maximumBytes) {
                    throw new EntryLimitExceeded(name);
                }
                if (bytes.length != entry.getSize() || extra || crc.getValue() != entry.getCrc()) {
                    throw new IOException("Corrupt archive entry");
                }
                return ByteBuffer.wrap(bytes).asReadOnlyBuffer();
            }
        }

        private void release() throws IOException {
            try {
                zip.close();
            } finally {
                Files.deleteIfExists(snapshot);
            }
        }
    }

    public static final class EntryLimitExceeded extends IOException {

        private EntryLimitExceeded(String name) {
            super("Archive entry exceeds its read limit: " + name);
        }
    }
}
