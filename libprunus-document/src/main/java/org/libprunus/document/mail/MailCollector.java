package org.libprunus.document.mail;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.mail.MailReading.Attachment;
import org.libprunus.document.mail.MailReading.Body;
import org.libprunus.document.mail.MailReading.Format;
import org.libprunus.document.mail.MailReading.Header;
import org.libprunus.document.mail.MailReading.Limits;
import org.libprunus.document.mail.MailReading.Message;
import org.libprunus.document.mail.MailReading.Reason;
import org.libprunus.file.FileInspectionBudget;

final class MailCollector {
    private final BooleanSupplier cancelled;
    private final FileInspectionBudget budget;
    private final @Nullable Output output;

    MailCollector(Limits limits, BooleanSupplier cancelled) {
        this.budget = limits.inspection().newBudget(limits.maximumInputBytes());
        this.cancelled = Objects.requireNonNull(cancelled);
        this.output = new Output(limits);
    }

    MailCollector(FileInspectionBudget budget) {
        this.budget = Objects.requireNonNull(budget);
        this.cancelled = () -> Thread.currentThread().isInterrupted();
        this.output = null;
    }

    void check() {
        if (cancelled.getAsBoolean()) throw refuse(Reason.STOPPED);
    }

    boolean reading() {
        return output != null;
    }

    FileInspectionBudget budget() {
        return budget;
    }

    long remainingOutputBytes() {
        return output == null ? Long.MAX_VALUE : output.remaining;
    }

    String decode(InputStream source, Charset charset) throws IOException {
        return decode(source, charset, remainingOutputBytes());
    }

    String decode(InputStream source, Charset charset, long maximumOutputBytes) throws IOException {
        return new MailText(this, MailText.Lines.PRESERVE, maximumOutputBytes).decode(source, charset);
    }

    String decodeBody(InputStream source, Charset charset) throws IOException {
        return new MailText(this, MailText.Lines.NORMALIZE, remainingOutputBytes()).decode(source, charset);
    }

    void header(Header header) {
        check();
        if (output == null) return;
        output.requireSpace(output.headers);
        charge(header.name());
        charge(header.value());
        header.encoded().ifPresent(this::charge);
        output.headers.add(header);
    }

    void body(Body body) {
        check();
        if (output == null) return;
        output.requireSpace(output.bodies);
        charge(body.text());
        output.bodies.add(body);
    }

    void attachment(Attachment attachment) {
        check();
        if (output == null) return;
        output.requireSpace(output.attachments);
        attachment.name().ifPresent(this::charge);
        attachment.mediaType().ifPresent(this::charge);
        attachment.contentId().ifPresent(this::charge);
        output.attachments.add(attachment);
    }

    private void charge(String value) {
        Output target = Objects.requireNonNull(output);
        long remaining = target.remaining;
        for (int index = 0; index < value.length(); ) {
            check();
            int end = index + Math.min(value.length() - index, MailText.CHUNK_SIZE);
            while (index < end) {
                int point = value.codePointAt(index);
                remaining = MailText.debit(remaining, point);
                index += Character.charCount(point);
            }
        }
        target.remaining = remaining;
    }

    Message message(Format format) {
        check();
        Output rows = Objects.requireNonNull(output);
        return new Message(format, rows.headers, rows.bodies, rows.attachments);
    }

    private static final class Output {
        private final List<Header> headers = new ArrayList<>();
        private final List<Body> bodies = new ArrayList<>();
        private final List<Attachment> attachments = new ArrayList<>();
        private final int maximumListItems;
        private long remaining;

        private Output(Limits limits) {
            maximumListItems = limits.maximumListItems();
            remaining = limits.maximumOutputBytes();
        }

        private void requireSpace(List<?> rows) {
            if (rows.size() >= maximumListItems) throw refuse(Reason.OUTPUT_LIMIT);
        }
    }

    static Failure refuse(Reason reason) {
        return new Failure(reason);
    }

    static final class Failure extends RuntimeException {
        private final Reason reason;

        private Failure(Reason reason) {
            super(reason.name(), null, false, false);
            this.reason = reason;
        }

        Reason reason() {
            return reason;
        }
    }
}
