package org.libprunus.document.mail;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import org.libprunus.document.mail.MailReading.Reason;

final class MailInput extends InputStream {
    private final InputStream source;
    private final MailCollector collector;
    private long remaining;
    private boolean ended;

    MailInput(InputStream source, MailCollector collector) {
        this.source = Objects.requireNonNull(source);
        this.collector = collector;
        this.remaining = collector.budget().maximumInputBytes();
    }

    @Override
    public int read() throws IOException {
        collector.check();
        if (ended) return -1;
        try {
            int value = source.read();
            if (value < 0) {
                ended = true;
                return -1;
            }
            if (remaining == 0) throw MailCollector.refuse(Reason.INPUT_LIMIT);
            remaining--;
            return value;
        } catch (IOException failure) {
            throw new SourceFailure(failure);
        }
    }

    @Override
    public int read(byte[] bytes, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, bytes.length);
        if (length == 0) return 0;
        collector.check();
        if (ended) return -1;
        if (remaining == 0) return read();
        int count;
        try {
            count = source.read(bytes, offset, (int) Math.min(length, remaining));
        } catch (IOException failure) {
            throw new SourceFailure(failure);
        }
        if (count < 0) {
            ended = true;
            return -1;
        }
        if (count == 0) {
            int value = read();
            if (value < 0) return -1;
            bytes[offset] = (byte) value;
            return 1;
        }
        remaining -= count;
        return count;
    }

    static final class SourceFailure extends IOException {
        SourceFailure(IOException original) {
            super("Mail source read failed", original);
        }

        IOException original() {
            return (IOException) Objects.requireNonNull(getCause());
        }
    }
}
