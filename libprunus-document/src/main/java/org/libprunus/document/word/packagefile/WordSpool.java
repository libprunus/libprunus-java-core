package org.libprunus.document.word.packagefile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.libprunus.core.file.OwnerOnlyFiles;
import org.libprunus.document.word.inspection.ExternalRelationships;
import org.libprunus.document.word.inspection.WordLimits;
import org.libprunus.document.word.inspection.WordRejection;
import org.libprunus.file.FileContentInspection;
import org.libprunus.file.FileInspectionLimits;
import org.libprunus.file.OfficeFileDetector;
import org.libprunus.file.OfficePackageInspection;
import org.libprunus.file.OfficePackageRefusal;
import org.libprunus.file.OfficePackageRequest;

public final class WordSpool implements AutoCloseable {
    public record Bounds(long templateBytes, long expandedBytes) {}

    public sealed interface Content {
        record Accepted(
                OPCPackage wordPackage,
                ExternalRelationships externalRelationships,
                long templateBytes,
                long expandedBytes)
                implements Content {}

        record Cancelled() implements Content {}

        record Rejected(WordRejection reason) implements Content {}
    }

    private final Path file;
    private final Content content;

    private WordSpool(Path file, Content content) {
        this.file = file;
        this.content = content;
    }

    /** An accepted spool holds the package opened with {@code access}; it is reverted when the spool closes. */
    public static WordSpool copyOf(InputStream template, WordLimits limits, PackageAccess access) throws IOException {
        return copyOf(template, limits, access, () -> Thread.currentThread().isInterrupted());
    }

    public static WordSpool copyOf(
            InputStream template, WordLimits limits, PackageAccess access, BooleanSupplier cancelled)
            throws IOException {
        return copyOf(template, limits, access, cancelled, OfficePackageRequest.Format.STANDARD);
    }

    public static WordSpool copyOf(
            InputStream template,
            WordLimits limits,
            PackageAccess access,
            BooleanSupplier cancelled,
            OfficePackageRequest.Format format)
            throws IOException {
        return copyOf(
                template,
                new Bounds(limits.maximumTemplateBytes(), limits.maximumExpandedBytes()),
                limits,
                access,
                WordPolicy.DEFAULT,
                cancelled,
                format);
    }

    public static WordSpool copyOf(
            InputStream template,
            Bounds bounds,
            WordLimits limits,
            PackageAccess access,
            WordPolicy policy,
            BooleanSupplier cancelled)
            throws IOException {
        return copyOf(template, bounds, limits, access, policy, cancelled, OfficePackageRequest.Format.STANDARD);
    }

    private static WordSpool copyOf(
            InputStream template,
            Bounds bounds,
            WordLimits limits,
            PackageAccess access,
            WordPolicy policy,
            BooleanSupplier cancelled,
            OfficePackageRequest.Format format)
            throws IOException {
        Path file = createOwnerOnly();
        try {
            long copied =
                    copy(template, file, Math.min(bounds.templateBytes(), limits.maximumTemplateBytes()), cancelled);
            if (cancelled.getAsBoolean() || copied == CANCELLED) {
                return new WordSpool(file, new Content.Cancelled());
            }
            if (copied == TOO_LARGE) {
                return new WordSpool(file, new Content.Rejected(WordRejection.TOO_LARGE));
            }
            return new WordSpool(
                    file,
                    classify(
                            file,
                            new Bounds(copied, Math.min(bounds.expandedBytes(), limits.maximumExpandedBytes())),
                            inspectionLimits(limits),
                            access,
                            policy,
                            cancelled,
                            format));
        } catch (IOException | RuntimeException | Error failure) {
            discard(file, failure);
            throw failure;
        }
    }

    private static Path createOwnerOnly() throws IOException {
        try {
            return Files.createTempFile("word-template", ".docx", OwnerOnlyFiles.creationAttribute());
        } catch (UnsupportedOperationException unavailable) {
            throw new IOException("Owner-only Word storage unavailable", unavailable);
        }
    }

    private static void discard(Path file, Throwable failure) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException cleanup) {
            failure.addSuppressed(cleanup);
        }
    }

    public Content content() {
        return content;
    }

    @Override
    public void close() throws IOException {
        try {
            if (content instanceof Content.Accepted accepted) {
                accepted.wordPackage().revert();
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static final long CANCELLED = -2;
    private static final long TOO_LARGE = -1;

    private static long copy(InputStream template, Path file, long maximumBytes, BooleanSupplier cancelled)
            throws IOException {
        byte[] buffer = new byte[8192];
        long copied = 0;
        try (OutputStream sink = Files.newOutputStream(file)) {
            while (!cancelled.getAsBoolean()) {
                if (copied == maximumBytes) {
                    return template.read() < 0 ? copied : TOO_LARGE;
                }
                int length = template.read(buffer, 0, (int) Math.min(buffer.length, maximumBytes - copied));
                if (length < 0) {
                    return copied;
                }
                if (length == 0) {
                    int next = template.read();
                    if (next < 0) return copied;
                    sink.write(next);
                    copied++;
                } else {
                    sink.write(buffer, 0, length);
                    copied += length;
                }
            }
            return CANCELLED;
        }
    }

    private static FileInspectionLimits inspectionLimits(WordLimits limits) {
        return FileInspectionLimits.builder()
                .maximumExpandedBytes(limits.maximumExpandedBytes())
                .maximumMembers(limits.maximumPackageEntries())
                .maximumDepth(1)
                .jsonMaximumDepth(1)
                .jsonMaximumNumberLength(1)
                .jsonMaximumStringLength(1)
                .jsonMaximumNameLength(1)
                .maximumOfficeXmlDepth(limits.maximumOfficeXmlDepth())
                .build();
    }

    private static Content classify(
            Path file,
            Bounds bounds,
            FileInspectionLimits limits,
            PackageAccess access,
            WordPolicy policy,
            BooleanSupplier cancelled,
            OfficePackageRequest.Format format)
            throws IOException {
        var request = OfficePackageRequest.builder()
                .format(format)
                .detector(new OfficeFileDetector(OfficeFileDetector.Kind.WORD, format))
                .input(file)
                .limits(limits)
                .maximumExpandedBytes(bounds.expandedBytes())
                .maximumXmlNodes(WordLimits.DEFAULT_XML_NODES)
                .cancelled(cancelled)
                .build();
        return switch (FileContentInspection.inspectOfficePackage(request)) {
            case OfficePackageInspection.Cancelled ignored -> new Content.Cancelled();
            case OfficePackageInspection.Rejected rejected -> new Content.Rejected(rejectionOf(rejected.reason()));
            case OfficePackageInspection.Checked checked -> {
                var relationships = WordRelationships.externalTypes(checked);
                if (cancelled.getAsBoolean()) yield new Content.Cancelled();
                if (access == PackageAccess.READ_WRITE
                        && !relationships.types().stream().allMatch(policy.allows())) {
                    yield new Content.Rejected(WordRejection.EXTERNAL_RELATIONSHIP_NOT_ALLOWED);
                }
                try {
                    yield new Content.Accepted(
                            OPCPackage.open(file.toFile(), access),
                            relationships,
                            bounds.templateBytes(),
                            checked.expandedBytes());
                } catch (InvalidFormatException unreadable) {
                    yield new Content.Rejected(WordRejection.NOT_A_WORD_DOCUMENT);
                }
            }
        };
    }

    private static WordRejection rejectionOf(OfficePackageRefusal reason) {
        return switch (reason) {
            case FORMAT, XML_UNREADABLE -> WordRejection.NOT_A_WORD_DOCUMENT;
            case ENCRYPTED -> WordRejection.ENCRYPTED;
            case EXPANDED_BYTES -> WordRejection.UNPACKED_TOO_LARGE;
            case MEMBERS -> WordRejection.TOO_MANY_PACKAGE_ENTRIES;
            case XML_STRUCTURE, TOO_COMPLEX -> WordRejection.TOO_COMPLEX;
            case XML_DTD_FORBIDDEN -> WordRejection.XML_DTD_FORBIDDEN;
            case AMBIGUOUS_MEMBER -> WordRejection.AMBIGUOUS_PACKAGE_MEMBER;
            case RELATIONSHIPS_UNREADABLE -> WordRejection.RELATIONSHIPS_UNREADABLE;
            case INCONSISTENT_ENTRY -> WordRejection.INCONSISTENT_PACKAGE_ENTRY;
        };
    }
}
