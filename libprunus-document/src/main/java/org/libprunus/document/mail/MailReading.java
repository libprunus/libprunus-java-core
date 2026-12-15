package org.libprunus.document.mail;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.file.FileInspectionBudget;
import org.libprunus.file.FileInspectionLimits;
import org.libprunus.file.FileInspectionResult;
import org.libprunus.file.StreamingFileContentDetector;

/** Reads saved messages as data without extracting or opening attachments. */
public final class MailReading {
    private MailReading() {}

    public enum Format {
        MSG,
        EML
    }

    public enum Origin {
        TRANSPORT,
        PROPERTY
    }

    public enum Representation {
        PLAIN,
        HTML,
        RTF
    }

    public enum Kind {
        FILE,
        MESSAGE,
        OBJECT,
        REFERENCE,
        OTHER
    }

    public enum Disposition {
        INLINE,
        ATTACHMENT,
        UNSPECIFIED
    }

    public record Header(Origin origin, String name, String value, Optional<String> encoded) {
        public Header {
            Objects.requireNonNull(origin);
            Objects.requireNonNull(name);
            Objects.requireNonNull(value);
            Objects.requireNonNull(encoded);
        }

        static Builder builder() {
            return new Builder();
        }

        static final class Builder {
            private @Nullable Origin origin;
            private @Nullable String name;
            private @Nullable String value;
            private Optional<String> encoded = Optional.empty();

            Builder origin(Origin origin) {
                this.origin = origin;
                return this;
            }

            Builder name(String name) {
                this.name = name;
                return this;
            }

            Builder value(String value) {
                this.value = value;
                return this;
            }

            Builder encoded(Optional<String> encoded) {
                this.encoded = encoded;
                return this;
            }

            Header build() {
                return new Header(
                        Objects.requireNonNull(origin),
                        Objects.requireNonNull(name),
                        Objects.requireNonNull(value),
                        encoded);
            }
        }

        @Override
        public String toString() {
            return "Header[redacted]";
        }
    }

    /** Plain text and HTML use LF. RTF maps each source octet directly to one character. */
    public record Body(Representation representation, String text) {
        public Body {
            Objects.requireNonNull(representation);
            Objects.requireNonNull(text);
        }

        @Override
        public String toString() {
            return "Body[redacted]";
        }
    }

    public record Attachment(
            Kind kind,
            Disposition disposition,
            Optional<String> name,
            Optional<String> mediaType,
            Optional<String> contentId) {
        public Attachment {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(disposition);
            Objects.requireNonNull(name);
            Objects.requireNonNull(mediaType);
            Objects.requireNonNull(contentId);
        }

        static Builder builder() {
            return new Builder();
        }

        static final class Builder {
            private @Nullable Kind kind;
            private @Nullable Disposition disposition;
            private Optional<String> name = Optional.empty();
            private Optional<String> mediaType = Optional.empty();
            private Optional<String> contentId = Optional.empty();

            Builder kind(Kind kind) {
                this.kind = kind;
                return this;
            }

            Builder disposition(Disposition disposition) {
                this.disposition = disposition;
                return this;
            }

            Builder name(Optional<String> name) {
                this.name = name;
                return this;
            }

            Builder mediaType(Optional<String> mediaType) {
                this.mediaType = mediaType;
                return this;
            }

            Builder contentId(Optional<String> contentId) {
                this.contentId = contentId;
                return this;
            }

            Attachment build() {
                return new Attachment(
                        Objects.requireNonNull(kind), Objects.requireNonNull(disposition), name, mediaType, contentId);
            }
        }

        @Override
        public String toString() {
            return "Attachment[redacted]";
        }
    }

    public sealed interface Result permits Message, Refused {}

    public record Message(Format format, List<Header> headers, List<Body> bodies, List<Attachment> attachments)
            implements Result {
        public Message {
            Objects.requireNonNull(format);
            headers = List.copyOf(headers);
            bodies = List.copyOf(bodies);
            attachments = List.copyOf(attachments);
        }

        @Override
        public String toString() {
            return "Message[redacted]";
        }
    }

    public enum Reason {
        INVALID_CONTENT,
        UNSUPPORTED,
        DECODING,
        ENCRYPTED,
        INPUT_LIMIT,
        EXPANDED_LIMIT,
        MEMBER_LIMIT,
        COMPLEXITY_LIMIT,
        OUTPUT_LIMIT,
        STOPPED
    }

    public record Refused(Reason reason) implements Result {
        public Refused {
            Objects.requireNonNull(reason);
        }
    }

    /** Bounds original bytes, inspection work, cumulative UTF-8 text bytes and rows per list. */
    public static final class Limits {
        private final long maximumInputBytes;
        private final FileInspectionLimits inspection;
        private final long maximumOutputBytes;
        private final int maximumListItems;

        private Limits(Builder builder) {
            if (builder.maximumInputBytes < 0 || builder.maximumOutputBytes < 0 || builder.maximumListItems <= 0) {
                throw new IllegalArgumentException("Invalid or missing mail limits");
            }
            maximumInputBytes = builder.maximumInputBytes;
            inspection = Objects.requireNonNull(builder.inspection);
            maximumOutputBytes = builder.maximumOutputBytes;
            maximumListItems = builder.maximumListItems;
        }

        public long maximumInputBytes() {
            return maximumInputBytes;
        }

        public FileInspectionLimits inspection() {
            return inspection;
        }

        public long maximumOutputBytes() {
            return maximumOutputBytes;
        }

        public int maximumListItems() {
            return maximumListItems;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private long maximumInputBytes = -1;
            private @Nullable FileInspectionLimits inspection;
            private long maximumOutputBytes = -1;
            private int maximumListItems;

            private Builder() {}

            public Builder maximumInputBytes(long value) {
                maximumInputBytes = value;
                return this;
            }

            public Builder inspection(FileInspectionLimits value) {
                inspection = Objects.requireNonNull(value);
                return this;
            }

            public Builder maximumOutputBytes(long value) {
                maximumOutputBytes = value;
                return this;
            }

            public Builder maximumListItems(int value) {
                maximumListItems = value;
                return this;
            }

            public Limits build() {
                return new Limits(this);
            }
        }
    }

    private static final Detector OUTLOOK = new Detector(Format.MSG);
    private static final Detector INTERNET = new Detector(Format.EML);

    /** A reusable detector. Each inspection needs its own budget and leaves borrowed streams open. */
    public static StreamingFileContentDetector detector(Format format) {
        return switch (format) {
            case MSG -> OUTLOOK;
            case EML -> INTERNET;
        };
    }

    /** Reads a complete message without closing the caller's stream. */
    public static Result read(Format format, InputStream source, Limits limits, BooleanSupplier cancelled)
            throws IOException {
        var collector = new MailCollector(limits, cancelled);
        try {
            parse(format, source, collector);
            Message message = collector.message(format);
            collector.check();
            return message;
        } catch (FileInspectionBudget.Exceeded exceeded) {
            return new Refused(
                    switch (exceeded.result()) {
                        case TOO_COMPLEX -> Reason.COMPLEXITY_LIMIT;
                        case TOO_MANY_MEMBERS -> Reason.MEMBER_LIMIT;
                        case EXPANDED_TOO_LARGE -> Reason.EXPANDED_LIMIT;
                        case ENCRYPTED, MATCH, MISMATCH -> throw new IllegalStateException(exceeded);
                    });
        } catch (MailCollector.Failure failure) {
            return new Refused(failure.reason());
        }
    }

    private static void parse(Format format, InputStream source, MailCollector collector) throws IOException {
        Objects.requireNonNull(format);
        var input = new MailInput(source, collector);
        collector.check();
        try {
            switch (format) {
                case MSG -> OutlookMail.read(input, collector);
                case EML -> InternetMail.read(input, collector);
            }
            if (input.read() != -1) throw MailCollector.refuse(Reason.INVALID_CONTENT);
            collector.check();
        } catch (MailInput.SourceFailure failure) {
            throw failure.original();
        }
    }

    private record Detector(Format format) implements StreamingFileContentDetector {
        @Override
        public FileInspectionResult inspect(Path path, FileInspectionBudget budget) throws IOException {
            Objects.requireNonNull(budget);
            try (InputStream source = Files.newInputStream(path)) {
                return inspect(source, budget);
            }
        }

        @Override
        public FileInspectionResult inspect(InputStream source, FileInspectionBudget budget) throws IOException {
            try {
                parse(format, source, new MailCollector(budget));
                return FileInspectionResult.MATCH;
            } catch (FileInspectionBudget.Exceeded exceeded) {
                return exceeded.result();
            } catch (MailCollector.Failure failure) {
                return switch (failure.reason()) {
                    case INVALID_CONTENT, UNSUPPORTED, DECODING -> FileInspectionResult.MISMATCH;
                    case ENCRYPTED -> FileInspectionResult.ENCRYPTED;
                    case INPUT_LIMIT, EXPANDED_LIMIT -> FileInspectionResult.EXPANDED_TOO_LARGE;
                    case MEMBER_LIMIT -> FileInspectionResult.TOO_MANY_MEMBERS;
                    case COMPLEXITY_LIMIT, OUTPUT_LIMIT -> FileInspectionResult.TOO_COMPLEX;
                    case STOPPED -> throw new InterruptedIOException();
                };
            }
        }
    }
}
