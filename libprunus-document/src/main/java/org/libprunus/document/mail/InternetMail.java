package org.libprunus.document.mail;

import static org.libprunus.document.mail.MailCollector.refuse;
import static org.libprunus.document.mail.MailReading.Reason.DECODING;
import static org.libprunus.document.mail.MailReading.Reason.INVALID_CONTENT;
import static org.libprunus.document.mail.MailReading.Reason.UNSUPPORTED;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import org.apache.james.mime4j.MimeException;
import org.apache.james.mime4j.MimeIOException;
import org.apache.james.mime4j.codec.Base64InputStream;
import org.apache.james.mime4j.codec.QuotedPrintableInputStream;
import org.apache.james.mime4j.io.MaxLineLimitException;
import org.apache.james.mime4j.stream.BodyDescriptor;
import org.apache.james.mime4j.stream.EntityState;
import org.apache.james.mime4j.stream.MimeTokenStream;
import org.apache.james.mime4j.stream.RawField;
import org.apache.james.mime4j.stream.RecursionMode;
import org.libprunus.document.mail.MailEntity.Role;
import org.libprunus.document.mail.MailHeaders.Context;
import org.libprunus.document.mail.MailReading.Body;
import org.libprunus.document.mail.MailReading.Representation;

final class InternetMail {
    private final MailCollector collector;
    private final MailHeaders headers;
    private final MimeTokenStream stream;
    private final Deque<MailEntity> stack = new ArrayDeque<>();
    private final byte[] buffer = new byte[MailText.CHUNK_SIZE];
    private long remaining;
    private Stage stage = Stage.INITIAL;

    private enum Stage {
        INITIAL,
        MESSAGE,
        FINISHED
    }

    private InternetMail(MailCollector collector) {
        this.collector = collector;
        headers = new MailHeaders(collector);
        remaining = collector.budget().maximumExpandedBytes();
        stream = headers.parser(collector.budget().maximumInputBytes(), RecursionMode.M_NO_RECURSE);
    }

    static void read(MailInput input, MailCollector collector) throws IOException {
        new InternetMail(collector).walk(input);
    }

    private void walk(MailInput input) throws IOException {
        stream.parse(input);
        try {
            for (var state = stream.getState(); state != EntityState.T_END_OF_STREAM; state = stream.next()) {
                collector.check();
                accept(state);
            }
            if (stage != Stage.FINISHED || !stack.isEmpty()) throw refuse(INVALID_CONTENT);
        } catch (MailInput.SourceFailure source) {
            throw source;
        } catch (MimeException | IOException malformed) {
            throw MailHeaders.failure(malformed);
        } finally {
            stream.stop();
            while (!stack.isEmpty()) pop();
        }
    }

    private void accept(EntityState state) throws IOException {
        switch (state) {
            case T_START_MESSAGE -> {
                if (stage != Stage.INITIAL) throw refuse(INVALID_CONTENT);
                stage = Stage.MESSAGE;
                collector.budget().enterContainer();
                stack.push(new MailEntity(collector));
            }
            case T_START_BODYPART -> {
                collector.budget().consumeMember();
                collector.budget().enterContainer();
                stack.push(current().child());
                headers.context(Context.PART);
            }
            case T_START_HEADER -> current().require(Role.HEADERS);
            case T_FIELD -> {
                var field = (RawField) stream.getField();
                debit(field.getRaw().length());
                String value = MailHeaders.value(field);
                if (stack.size() == 1) headers.add(field, value);
                current().field(field, value);
            }
            case T_END_HEADER -> {
                if (stack.size() == 1) headers.requireMessage();
                current().endHeaders();
            }
            case T_START_MULTIPART -> current().select(stream.getBodyDescriptor(), true);
            case T_PREAMBLE, T_EPILOGUE -> discard(meter(stream.getInputStream()));
            case T_END_MULTIPART -> current().endMultipart();
            case T_BODY -> body(stream.getBodyDescriptor());
            case T_END_BODYPART -> {
                if (stack.size() < 2) throw refuse(INVALID_CONTENT);
                current().finish();
                pop();
                headers.context(stack.size() == 1 ? Context.ROOT : Context.PART);
            }
            case T_END_MESSAGE -> {
                if (stack.size() != 1) throw refuse(INVALID_CONTENT);
                current().finish();
                pop();
                stage = Stage.FINISHED;
            }
            case T_RAW_ENTITY, T_END_OF_STREAM -> throw refuse(INVALID_CONTENT);
        }
    }

    private MailEntity current() {
        if (stack.isEmpty()) throw refuse(INVALID_CONTENT);
        return stack.element();
    }

    private void pop() {
        stack.pop();
        collector.budget().leaveContainer();
    }

    private void body(BodyDescriptor descriptor) throws IOException {
        Role role = current().select(descriptor, false);
        if (headers.headerOnly() || role == Role.INVENTORY || role == Role.SKIP) {
            discard(meter(stream.getInputStream()));
            return;
        }
        switch (descriptor.getTransferEncoding().toLowerCase(Locale.ROOT)) {
            case "7bit", "8bit", "binary", "quoted-printable", "base64" -> {
                headers.context(Context.TRANSFER);
                try {
                    InputStream decoded = stream.getDecodedInputStream();
                    try {
                        readBody(meter(decoded), role, descriptor);
                        if (decoded instanceof Base64InputStream) finishBase64();
                    } finally {
                        if (decoded instanceof Base64InputStream || decoded instanceof QuotedPrintableInputStream) {
                            decoded.close();
                        }
                    }
                } catch (MailInput.SourceFailure | MimeIOException | MaxLineLimitException structural) {
                    throw structural;
                } catch (IOException transfer) {
                    throw refuse(DECODING);
                } finally {
                    headers.context(stack.size() == 1 ? Context.ROOT : Context.PART);
                }
            }
            default -> {
                if (collector.reading()) throw refuse(UNSUPPORTED);
                discard(meter(stream.getInputStream()));
            }
        }
    }

    // A padded final quantum can end the decoder before the enclosing part ends.
    private void finishBase64() throws IOException {
        InputStream tail = stream.getInputStream();
        int count;
        while ((count = tail.read(buffer)) >= 0) {
            collector.check();
            for (int index = 0; index < count; index++) {
                switch (buffer[index]) {
                    case ' ', '\t', '\r', '\n', '=' -> {}
                    default -> throw refuse(DECODING);
                }
            }
        }
    }

    private void readBody(InputStream source, Role role, BodyDescriptor descriptor) throws IOException {
        if (!collector.reading()) {
            discard(source);
            return;
        }
        var representation = switch (role) {
            case PLAIN -> Representation.PLAIN;
            case HTML -> Representation.HTML;
            case RTF -> Representation.RTF;
            default -> throw refuse(INVALID_CONTENT);
        };
        String value = switch (representation) {
            case RTF -> collector.decode(source, StandardCharsets.ISO_8859_1);
            case PLAIN, HTML -> collector.decodeBody(source, charset(descriptor));
        };
        collector.body(new Body(representation, value));
    }

    private static Charset charset(BodyDescriptor descriptor) {
        try {
            return descriptor.getCharset() == null
                    ? StandardCharsets.US_ASCII
                    : Charset.forName(descriptor.getCharset());
        } catch (IllegalArgumentException unsupported) {
            throw refuse(DECODING);
        }
    }

    private void debit(long count) {
        collector.budget().consumeExpandedBytes(count);
        remaining -= count;
    }

    private InputStream meter(InputStream source) {
        return new InputStream() {
            @Override
            public int read() throws IOException {
                collector.check();
                int next = source.read();
                if (next >= 0) debit(1);
                return next;
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                if (length == 0) return 0;
                collector.check();
                if (remaining == 0) return read();
                int count = source.read(bytes, offset, (int) Math.min(length, remaining));
                if (count == 0) {
                    int next = read();
                    if (next < 0) return -1;
                    bytes[offset] = (byte) next;
                    return 1;
                }
                if (count > 0) debit(count);
                return count;
            }
        };
    }

    private void discard(InputStream source) throws IOException {
        while (source.read(buffer) >= 0) {
            collector.check();
        }
    }
}
