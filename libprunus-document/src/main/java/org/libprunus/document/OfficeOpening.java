package org.libprunus.document;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipFile;
import org.libprunus.core.file.OwnerOnlyFiles;
import org.libprunus.document.OfficeDocumentEditing.Format;
import org.libprunus.document.OfficeDocumentEditing.Limits;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Refusal;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeDocumentEditing.Revision;
import org.libprunus.document.OfficeDocumentEditing.Source;
import org.libprunus.file.FileContentInspection;
import org.libprunus.file.OfficePackageInspection;
import org.libprunus.file.OfficePackageRefusal;
import org.libprunus.file.OfficePackageRequest;

final class OfficeOpening {
    private static final int COPY_BUFFER_BYTES = 8192;

    private OfficeOpening() {}

    static Path temporary() throws IOException {
        return Files.createTempFile("office", ".bin", OwnerOnlyFiles.creationAttribute());
    }

    static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    static String hash(Path file) throws IOException {
        MessageDigest digest = digest();
        try (var input = new DigestInputStream(Files.newInputStream(file), digest)) {
            input.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    static Rejected refused(OfficePackageRefusal reason) {
        Reason named = switch (reason) {
            case ENCRYPTED -> Reason.ENCRYPTED;
            case EXPANDED_BYTES -> Reason.EXPANDED_BYTES;
            case FORMAT,
                    MEMBERS,
                    XML_STRUCTURE,
                    XML_UNREADABLE,
                    XML_DTD_FORBIDDEN,
                    AMBIGUOUS_MEMBER,
                    RELATIONSHIPS_UNREADABLE,
                    INCONSISTENT_ENTRY,
                    TOO_COMPLEX -> Reason.PACKAGE;
        };
        return new Rejected(new Refusal(named, Optional.of(reason), List.of()));
    }

    static OfficeDocumentEditing open(Source source) throws IOException {
        Path path = temporary();
        try {
            String copied = copy(source, path);
            OfficeDocumentEditing opened = check(path, source.format(), source.limits());
            if (!opened.revision().digest().equals(copied)) throw new Rejected(Reason.SELF_CHECK);
            return opened;
        } catch (IOException | RuntimeException | Error failure) {
            OfficeSaving.discard(failure, path);
            throw failure;
        }
    }

    private static String copy(Source source, Path target) throws IOException {
        MessageDigest digest = digest();
        long remaining = Math.max(0, source.limits().maximumBytes());
        byte[] buffer = new byte[COPY_BUFFER_BYTES];
        InputStream input = source.input();
        try (var output = Files.newOutputStream(target)) {
            while (true) {
                if (source.limits().cancelled().getAsBoolean()) throw new Rejected(Reason.CANCELLED);
                int wanted = remaining >= buffer.length ? buffer.length : (int) remaining + 1;
                int size = input.read(buffer, 0, wanted);
                if (size < 0) break;
                if (size == 0) {
                    int value = input.read();
                    if (value < 0) break;
                    buffer[0] = (byte) value;
                    size = 1;
                }
                if (size > remaining) throw new Rejected(Reason.INPUT_BYTES);
                output.write(buffer, 0, size);
                digest.update(buffer, 0, size);
                remaining -= size;
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    static OfficeDocumentEditing check(Path file, Format format, Limits limits) throws IOException {
        var preserved = new LinkedHashMap<String, String>();
        Map<String, String> binaryManifest = Map.of();
        OfficePackageInspection.Checked facts;
        if (format == Format.XLS) {
            var binary =
                    OfficeBinaryWorkbook.check(file, limits.inspection().maximumExpandedBytes(), limits.cancelled());
            facts = binary.checked();
            preserved.putAll(binary.protectedParts());
            binaryManifest = binary.manifest();
        } else {
            var request = OfficePackageRequest.builder()
                    .input(file)
                    .limits(limits.inspection())
                    .cancelled(limits.cancelled())
                    .detector(OfficeDocumentEditing.packageDetector(format))
                    .build();
            facts = switch (FileContentInspection.inspectOfficePackage(request)) {
                case OfficePackageInspection.Checked checked -> checked;
                case OfficePackageInspection.Cancelled ignored -> throw new Rejected(Reason.CANCELLED);
                case OfficePackageInspection.Rejected rejected -> throw refused(rejected.reason());
            };
            if (!format.word() && facts.namespace() == OfficePackageInspection.Namespace.STRICT) {
                throw new Rejected(Reason.FORMAT);
            }
            try (var zip = new ZipFile(file.toFile())) {
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    var entry = entries.nextElement();
                    String name = entry.getName().toLowerCase(Locale.ROOT);
                    if (name.endsWith(".bin") || name.contains("/media/") || name.contains("/embeddings/")) {
                        try (var input = zip.getInputStream(entry)) {
                            preserved.put(entry.getName(), hash(input));
                        }
                    }
                }
            }
        }
        var revision = new Revision(hash(file), format, facts, Map.copyOf(preserved));
        return new OfficeDocumentEditing(file, limits, revision, binaryManifest);
    }

    private static String hash(InputStream input) throws IOException {
        MessageDigest digest = digest();
        new DigestInputStream(input, digest).transferTo(OutputStream.nullOutputStream());
        return HexFormat.of().formatHex(digest.digest());
    }
}
