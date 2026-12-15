package org.libprunus.document.mail;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import org.libprunus.document.mail.MailReading.Reason;

final class MailText {
    static final int CHUNK_SIZE = 8192;

    enum Lines {
        PRESERVE,
        NORMALIZE
    }

    private final MailCollector collector;
    private final Lines lines;
    private final StringBuilder text;
    private long remaining;
    private int storageWidth = Byte.BYTES;
    private char pendingHigh;
    private boolean afterCarriageReturn;

    MailText(MailCollector collector, Lines lines, long remaining) {
        this.collector = collector;
        this.lines = lines;
        this.remaining = remaining;
        text = new StringBuilder((int) Math.min(remaining, 16));
    }

    String decode(InputStream source, Charset charset) throws IOException {
        collector.check();
        CharsetDecoder decoder = charset.newDecoder();
        ByteBuffer input = ByteBuffer.allocate(CHUNK_SIZE);
        CharBuffer output = CharBuffer.allocate((int) Math.max(2, Math.min(remaining, CHUNK_SIZE)));
        boolean end;
        do {
            collector.check();
            if (!input.hasRemaining()) throw MailCollector.refuse(Reason.DECODING);
            int count = source.read(input.array(), input.position(), input.remaining());
            if (count == 0) {
                int value = source.read();
                if (value < 0) count = -1;
                else input.put((byte) value);
            } else if (count > 0) {
                input.position(input.position() + count);
            }
            end = count < 0;
            input.flip();
            while (accept(decoder.decode(input, output, end), output)) {
                collector.check();
            }
            input.compact();
        } while (!end);
        while (accept(decoder.flush(output), output)) {
            collector.check();
        }
        if (pendingHigh != 0) throw MailCollector.refuse(Reason.DECODING);
        collector.check();
        return text.toString();
    }

    private boolean accept(CoderResult result, CharBuffer output) {
        collector.check();
        if (result.isError() || (result.isOverflow() && output.position() == 0)) {
            throw MailCollector.refuse(Reason.DECODING);
        }
        output.flip();
        while (output.hasRemaining()) {
            char next = output.get();
            if (pendingHigh != 0) {
                if (!Character.isLowSurrogate(next)) throw MailCollector.refuse(Reason.DECODING);
                append(Character.toCodePoint(pendingHigh, next));
                pendingHigh = 0;
            } else if (Character.isHighSurrogate(next)) {
                pendingHigh = next;
            } else {
                append(next);
            }
        }
        output.clear();
        return result.isOverflow();
    }

    private void append(int point) {
        if (lines == Lines.NORMALIZE) {
            boolean skip = afterCarriageReturn && point == '\n';
            afterCarriageReturn = point == '\r';
            if (skip) return;
            if (afterCarriageReturn) point = '\n';
        }
        remaining = debit(remaining, point);
        if (point > 0xff) storageWidth = Character.BYTES;
        if (text.length() >= Integer.MAX_VALUE / storageWidth - Character.charCount(point)) {
            throw MailCollector.refuse(Reason.OUTPUT_LIMIT);
        }
        text.appendCodePoint(point);
    }

    static long debit(long remaining, int point) {
        if (point >= Character.MIN_SURROGATE && point <= Character.MAX_SURROGATE) {
            throw MailCollector.refuse(Reason.DECODING);
        }
        int width = point < 0x80 ? 1 : point < 0x800 ? 2 : point < 0x10000 ? 3 : 4;
        if (width > remaining) throw MailCollector.refuse(Reason.OUTPUT_LIMIT);
        return remaining - width;
    }
}
