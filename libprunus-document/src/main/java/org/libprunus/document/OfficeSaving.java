package org.libprunus.document;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing.Delta;
import org.libprunus.document.OfficeDocumentEditing.Format;
import org.libprunus.document.OfficeDocumentEditing.Limits;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeDocumentEditing.Reopen;
import org.libprunus.document.OfficeDocumentEditing.Revision;
import org.libprunus.document.OfficeDocumentEditing.Serialization;
import org.libprunus.file.OfficeFileDetector;
import org.libprunus.file.OfficePackageRefusal;
import org.libprunus.file.OfficePackageRequest;

final class OfficeSaving {
    private static final int COPY_BUFFER_BYTES = 8192;

    private OfficeSaving() {}

    static Revision save(
            OfficeDocumentEditing file,
            Serialization writer,
            Reopen reader,
            Map<String, String> expected,
            Delta delta,
            OutputStream output)
            throws IOException {
        Limits limits = file.limits();
        Revision base = file.revision();
        Path emission = OfficeOpening.temporary();
        Path candidate = emission;
        Throwable primary = null;
        try {
            write(emission, limits, sink -> writer.write(sink));
            if (base.format() != Format.XLS) {
                candidate = OfficeOpening.temporary();
                write(
                        candidate,
                        limits,
                        sink -> OfficePackageWriting.overlay(file.path(), emission, delta, sink, limits.cancelled()));
            }
            OfficeDocumentEditing checked = inspect(candidate, base.format(), limits);
            if (!OfficePreservation.predicted(file, checked, delta)
                    || !reader.snapshot(checked).equals(expected)) throw new Rejected(Reason.SELF_CHECK);
            if (limits.cancelled().getAsBoolean()) throw new Rejected(Reason.CANCELLED);
            transfer(candidate, output, limits.cancelled());
            return checked.revision();
        } catch (IOException | RuntimeException | Error failure) {
            primary = failure;
            throw failure;
        } finally {
            discard(primary, emission, candidate);
        }
    }

    static Revision saveAs(OfficeDocumentEditing file, Format target, OutputStream output) throws IOException {
        Limits limits = file.limits();
        Revision source = file.revision();
        if (source.format() == target) {
            if (!OfficeOpening.hash(file.path()).equals(source.digest())) throw new Rejected(Reason.SELF_CHECK);
            transfer(file.path(), output, limits.cancelled());
            return source;
        }
        String mainPart = OfficePreservation.mainPart(source.checked());
        String contentType = OfficeFileDetector.Kind.WORD
                .mainContentType(
                        target.macroEnabled()
                                ? OfficePackageRequest.Format.MACRO_ENABLED
                                : OfficePackageRequest.Format.STANDARD)
                .orElseThrow();
        Path derived = OfficeOpening.temporary();
        Throwable primary = null;
        try {
            write(
                    derived,
                    limits,
                    sink -> OfficePackageWriting.retype(file.path(), mainPart, contentType, sink, limits.cancelled()));
            OfficeDocumentEditing converted = inspect(derived, target, limits);
            if (!OfficePreservation.retyped(file, converted, mainPart, contentType)) {
                throw new Rejected(Reason.SELF_CHECK);
            }
            if (limits.cancelled().getAsBoolean()) throw new Rejected(Reason.CANCELLED);
            transfer(derived, output, limits.cancelled());
            return converted.revision();
        } catch (IOException | RuntimeException | Error failure) {
            primary = failure;
            throw failure;
        } finally {
            discard(primary, derived);
        }
    }

    static void discard(@Nullable Throwable primary, Path... files) throws IOException {
        IOException first = null;
        for (Path file : files) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException cleanup) {
                if (primary != null) {
                    primary.addSuppressed(cleanup);
                } else if (first == null) {
                    first = cleanup;
                } else {
                    first.addSuppressed(cleanup);
                }
            }
        }
        if (first != null) throw first;
    }

    private static void write(Path target, Limits limits, Filling filling) throws IOException {
        try (var sink = Files.newOutputStream(target)) {
            var bounded = new Bounded(sink, limits, Reason.OUTPUT_BYTES);
            filling.fill(bounded);
            bounded.finish();
        }
    }

    private static OfficeDocumentEditing inspect(Path candidate, Format format, Limits limits) throws IOException {
        try {
            return OfficeOpening.check(candidate, format, limits);
        } catch (Rejected rejected) {
            throw candidateFailure(rejected);
        }
    }

    private static Rejected candidateFailure(Rejected rejected) {
        var refusal = rejected.refusal();
        boolean preserved = switch (refusal.reason()) {
            case CANCELLED, INPUT_BYTES, OUTPUT_BYTES, EXPANDED_BYTES, PARAGRAPHS, RESULT_ITEMS -> true;
            case PACKAGE -> refusal.detail().filter(OfficeSaving::limit).isPresent();
            case READ_ONLY,
                    PROTECTED,
                    FORMAT,
                    STYLE,
                    ADDRESS,
                    UNSUPPORTED_DEPENDENCY,
                    EXTERNAL_FORMULA,
                    SELF_CHECK,
                    PRECISION,
                    UNMAPPED_VALUE,
                    FORMULA,
                    ENCRYPTED,
                    EVENT_READ_ONLY -> false;
        };
        return preserved ? rejected : new Rejected(Reason.SELF_CHECK);
    }

    private static boolean limit(OfficePackageRefusal detail) {
        return switch (detail) {
            case MEMBERS, XML_STRUCTURE, TOO_COMPLEX -> true;
            case FORMAT,
                    ENCRYPTED,
                    EXPANDED_BYTES,
                    XML_UNREADABLE,
                    XML_DTD_FORBIDDEN,
                    AMBIGUOUS_MEMBER,
                    RELATIONSHIPS_UNREADABLE,
                    INCONSISTENT_ENTRY -> false;
        };
    }

    static void transfer(Path source, OutputStream output, BooleanSupplier cancelled) throws IOException {
        try (InputStream input = Files.newInputStream(source)) {
            byte[] buffer = new byte[COPY_BUFFER_BYTES];
            int size;
            while ((size = input.read(buffer)) >= 0) {
                if (cancelled.getAsBoolean()) throw new Rejected(Reason.CANCELLED);
                output.write(buffer, 0, size);
            }
        }
    }

    @FunctionalInterface
    interface Filling {
        void fill(OutputStream sink) throws IOException;
    }

    static final class Bounded extends OutputStream {
        private final OutputStream target;
        private final Limits limits;
        private final Reason overflow;
        private long count;
        private @Nullable IOException failure;

        Bounded(OutputStream target, Limits limits, Reason overflow) {
            this.target = target;
            this.limits = limits;
            this.overflow = overflow;
        }

        private void reserve(int size) throws IOException {
            IOException first = failure;
            if (first != null) throw first;
            if (limits.cancelled().getAsBoolean()) throw remember(new Rejected(Reason.CANCELLED));
            if (size > limits.maximumBytes() - count) throw remember(new Rejected(overflow));
            count += size;
        }

        private IOException remember(IOException cause) {
            if (failure == null) failure = cause;
            return cause;
        }

        void finish() throws IOException {
            IOException first = failure;
            if (first != null) throw first;
        }

        @Override
        public void write(int value) throws IOException {
            reserve(1);
            try {
                target.write(value);
            } catch (IOException cause) {
                throw remember(cause);
            }
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            reserve(length);
            try {
                target.write(bytes, offset, length);
            } catch (IOException cause) {
                throw remember(cause);
            }
        }
    }
}
