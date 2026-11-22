package org.libprunus.document.word;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Optional;
import org.apache.commons.io.input.BoundedInputStream;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.libprunus.file.FileContentInspection;
import org.libprunus.file.FileInspectionBudget;
import org.libprunus.file.FileInspectionLimits;
import org.libprunus.file.FileInspectionResult;
import org.libprunus.file.OfficeFileDetector;

final class WordSpool implements AutoCloseable {
    sealed interface Content {
        record Accepted(OPCPackage wordPackage) implements Content {}

        record Rejected(WordRejection reason) implements Content {}
    }

    private static final FileAttribute<?>[] OWNER_ONLY =
            FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
                    ? new FileAttribute<?>[] {
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
                    }
                    : new FileAttribute<?>[0];

    private final Path file;
    private final Content content;

    private WordSpool(Path file, Content content) {
        this.file = file;
        this.content = content;
    }

    /** An accepted spool holds the package opened with {@code access}; it is reverted when the spool closes. */
    static WordSpool copyOf(InputStream template, WordLimits limits, PackageAccess access) throws IOException {
        Path file = Files.createTempFile("word-template", ".docx", OWNER_ONLY);
        try {
            if (!copy(template, file, limits.maximumTemplateBytes())) {
                return new WordSpool(file, new Content.Rejected(WordRejection.TOO_LARGE));
            }
            return new WordSpool(file, classify(file, limits.inspectionLimits(), access));
        } catch (IOException | RuntimeException failure) {
            discard(file, failure);
            throw failure;
        }
    }

    private static void discard(Path file, Exception failure) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException cleanup) {
            failure.addSuppressed(cleanup);
        }
    }

    Content content() {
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

    private static boolean copy(InputStream template, Path file, long maximumBytes) throws IOException {
        try (BoundedInputStream bounded = BoundedInputStream.builder()
                        .setInputStream(template)
                        .setMaxCount(maximumBytes)
                        .setPropagateClose(false)
                        .get();
                OutputStream sink = Files.newOutputStream(file)) {
            bounded.transferTo(sink);
        }
        return template.read() < 0;
    }

    private static Content classify(Path file, FileInspectionLimits limits, PackageAccess access) throws IOException {
        FileInspectionBudget budget = limits.newBudget();
        FileInspectionResult result =
                FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget);
        Optional<WordRejection> rejection = rejectionOf(result);
        if (rejection.isPresent()) {
            return new Content.Rejected(rejection.get());
        }
        try {
            return new Content.Accepted(OPCPackage.open(file.toFile(), access));
        } catch (InvalidFormatException unreadable) {
            return new Content.Rejected(WordRejection.NOT_A_WORD_DOCUMENT);
        }
    }

    private static Optional<WordRejection> rejectionOf(FileInspectionResult result) {
        return switch (result) {
            case MATCH -> Optional.empty();
            case MISMATCH -> Optional.of(WordRejection.NOT_A_WORD_DOCUMENT);
            case ENCRYPTED -> Optional.of(WordRejection.ENCRYPTED);
            case EXPANDED_TOO_LARGE -> Optional.of(WordRejection.UNPACKED_TOO_LARGE);
            case TOO_MANY_MEMBERS -> Optional.of(WordRejection.TOO_MANY_PACKAGE_ENTRIES);
            case TOO_COMPLEX -> Optional.of(WordRejection.TOO_COMPLEX);
        };
    }
}
