package org.libprunus.document.mail;

import static org.libprunus.document.mail.MailCollector.refuse;
import static org.libprunus.document.mail.MailReading.Reason.COMPLEXITY_LIMIT;
import static org.libprunus.document.mail.MailReading.Reason.DECODING;
import static org.libprunus.document.mail.MailReading.Reason.INVALID_CONTENT;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.apache.james.mime4j.MimeException;
import org.apache.james.mime4j.codec.DecodeMonitor;
import org.apache.james.mime4j.codec.DecoderUtil;
import org.apache.james.mime4j.io.MaxHeaderLengthLimitException;
import org.apache.james.mime4j.io.MaxHeaderLimitException;
import org.apache.james.mime4j.io.MaxLineLimitException;
import org.apache.james.mime4j.io.MaxNestingDepthLimitException;
import org.apache.james.mime4j.io.MaxPartCountLimitException;
import org.apache.james.mime4j.stream.DefaultFieldBuilder;
import org.apache.james.mime4j.stream.EntityState;
import org.apache.james.mime4j.stream.Event;
import org.apache.james.mime4j.stream.MimeConfig;
import org.apache.james.mime4j.stream.MimeTokenStream;
import org.apache.james.mime4j.stream.RawField;
import org.apache.james.mime4j.stream.RecursionMode;
import org.apache.james.mime4j.util.MimeUtil;
import org.jspecify.annotations.Nullable;

final class MailHeaders extends DecodeMonitor {
    private final MailCollector collector;
    private final Set<String> names = new HashSet<>();
    private End end = End.SEPARATOR;
    private Context context = Context.ROOT;

    private enum End {
        SEPARATOR,
        EOF
    }

    enum Context {
        ROOT,
        PART,
        TRANSFER
    }

    MailHeaders(MailCollector collector) {
        this.collector = collector;
    }

    void context(Context context) {
        this.context = context;
    }

    @Override
    public boolean isListening() {
        return true;
    }

    @Override
    public boolean warn(String error, String action) {
        if (context == Context.TRANSFER) throw refuse(DECODING);
        if (Event.OBSOLETE_HEADER.toString().equals(error)) return false;
        if (context == Context.ROOT && Event.HEADERS_PREMATURE_END.toString().equals(error)) {
            end = End.EOF;
            return false;
        }
        return true;
    }

    boolean headerOnly() {
        return end == End.EOF;
    }

    MimeTokenStream parser(long bytes, RecursionMode mode) {
        int length = (int) Math.min(Integer.MAX_VALUE - 1L, bytes) + 1;
        int count = (int) Math.min(Integer.MAX_VALUE - 1L, bytes / 2) + 1;
        var config = MimeConfig.custom()
                .setStrictParsing(true)
                .setCountLineNumbers(false)
                .setMalformedHeaderStartsBody(false)
                .setMaxPartCount(collector.budget().maximumMembers())
                .setMaxNestingDepth(collector.budget().maximumDepth())
                .setMaxLineLen(length)
                .setMaxHeaderLen(length)
                .setMaxHeaderCount(count)
                .setMaxTotalHeaderCount(count)
                .setMaxTotalHeaderLen(bytes)
                .setMaxContentLen(bytes == Long.MAX_VALUE ? bytes : bytes + 1)
                .build();
        // A part with no fields still has a separator, which is not a malformed field.
        var fields = new DefaultFieldBuilder(length) {
            @Override
            public @Nullable RawField build() throws MimeException {
                return getRaw().length() == 0 ? null : super.build();
            }
        };
        var stream = new MimeTokenStream(config, this, fields, null);
        stream.setRecursionMode(mode);
        return stream;
    }

    static RuntimeException failure(Exception exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof MaxPartCountLimitException) return refuse(MailReading.Reason.MEMBER_LIMIT);
            if (cause instanceof MaxNestingDepthLimitException
                    || cause instanceof MaxHeaderLengthLimitException
                    || cause instanceof MaxHeaderLimitException
                    || cause instanceof MaxLineLimitException) {
                return refuse(COMPLEXITY_LIMIT);
            }
        }
        return refuse(INVALID_CONTENT);
    }

    static Set<String> read(String transport, MailCollector collector) throws IOException {
        collector.check();
        int separator = transport.indexOf("\r\n\r\n");
        int shortSeparator = transport.indexOf("\n\n");
        if (separator < 0 || shortSeparator >= 0 && shortSeparator < separator) separator = shortSeparator;
        String block = separator < 0 ? transport : transport.substring(0, separator);
        if (block.isEmpty() || block.startsWith("\r\n") || block.startsWith("\n")) return Set.of();
        byte[] bytes = (block + (block.endsWith("\n") ? "\r\n" : "\r\n\r\n")).getBytes(StandardCharsets.UTF_8);
        var headers = new MailHeaders(collector);
        var stream = headers.parser(bytes.length, RecursionMode.M_FLAT);
        stream.parse(new ByteArrayInputStream(bytes));
        try {
            for (var state = stream.getState(); state != EntityState.T_END_OF_STREAM; state = stream.next()) {
                collector.check();
                if (state == EntityState.T_FIELD) {
                    var field = (RawField) stream.getField();
                    headers.add(field, value(field));
                }
            }
            return headers.names;
        } catch (MimeException | IOException malformed) {
            throw failure(malformed);
        } finally {
            stream.stop();
        }
    }

    static String value(RawField field) {
        if (field.getName().isEmpty()) throw refuse(INVALID_CONTENT);
        var raw = field.getRaw();
        int offset = field.getDelimiterIdx() + 1;
        if (offset < raw.length() && raw.byteAt(offset) == ' ') offset++;
        try {
            var bytes = ByteBuffer.wrap(raw.toByteArray(), offset, raw.length() - offset);
            return MimeUtil.unfold(
                    StandardCharsets.UTF_8.newDecoder().decode(bytes).toString());
        } catch (CharacterCodingException invalid) {
            throw refuse(DECODING);
        }
    }

    void add(RawField field, String value) {
        String key = field.getNameLowerCase();
        names.add(key);
        if (!collector.reading()) return;
        String display = switch (key) {
            case "subject",
                    "comments",
                    "keywords",
                    "content-description",
                    "from",
                    "sender",
                    "reply-to",
                    "to",
                    "cc",
                    "bcc",
                    "resent-subject",
                    "resent-comments",
                    "resent-keywords",
                    "resent-content-description",
                    "resent-from",
                    "resent-sender",
                    "resent-reply-to",
                    "resent-to",
                    "resent-cc",
                    "resent-bcc" -> display(value);
            default -> value;
        };
        collector.header(MailReading.Header.builder()
                .origin(MailReading.Origin.TRANSPORT)
                .name(field.getName())
                .value(display)
                .encoded(display.equals(value) ? Optional.empty() : Optional.of(value))
                .build());
    }

    private static String display(String value) {
        if (!value.contains("=?")) return value;
        try {
            String decoded = DecoderUtil.decodeEncodedWords(value, DecodeMonitor.STRICT);
            return decoded.indexOf('�') >= 0 || decoded.contains("=?") ? value : decoded;
        } catch (IllegalArgumentException invalidWord) {
            return value;
        }
    }

    void requireMessage() {
        if (names.contains("mime-version") && names.contains("content-type")) return;
        for (String name : names) {
            switch (name) {
                case "date",
                        "from",
                        "sender",
                        "reply-to",
                        "to",
                        "cc",
                        "bcc",
                        "message-id",
                        "in-reply-to",
                        "references",
                        "subject",
                        "comments",
                        "keywords",
                        "resent-date",
                        "resent-from",
                        "resent-sender",
                        "resent-to",
                        "resent-cc",
                        "resent-bcc",
                        "resent-message-id",
                        "return-path",
                        "received" -> {
                    return;
                }
                default -> {
                    // Extension fields alone do not identify a message.
                }
            }
        }
        throw refuse(INVALID_CONTENT);
    }
}
