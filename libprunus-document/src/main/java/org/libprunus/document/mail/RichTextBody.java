package org.libprunus.document.mail;

import static org.libprunus.document.mail.MailCollector.refuse;
import static org.libprunus.document.mail.MailReading.Reason.COMPLEXITY_LIMIT;
import static org.libprunus.document.mail.MailReading.Reason.INVALID_CONTENT;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import org.apache.poi.hmef.CompressedRTF;
import org.apache.poi.poifs.filesystem.DocumentEntry;
import org.apache.poi.poifs.filesystem.DocumentInputStream;
import org.apache.poi.util.LittleEndian;
import org.apache.poi.util.RecordFormatException;

final class RichTextBody extends OutputStream {
    private static final int HEADER_SIZE = 16;
    private static final int MAXIMUM_PADDING = 7;
    private final MailCollector collector;
    private final StringBuilder text = new StringBuilder();
    private final long length;
    private long count;
    private long remainingOutput;

    private RichTextBody(MailCollector collector, long length) {
        this.collector = collector;
        this.length = length;
        remainingOutput = collector.remainingOutputBytes();
    }

    static void read(DocumentEntry entry, MailCollector collector) throws IOException {
        collector.check();
        try (DocumentInputStream stream = new DocumentInputStream(entry)) {
            byte[] header = stream.readNBytes(HEADER_SIZE);
            if (header.length != HEADER_SIZE || LittleEndian.getUInt(header, 0) + 4 != entry.getSize()) {
                throw refuse(INVALID_CONTENT);
            }
            long length = LittleEndian.getUInt(header, 4);
            int signature = LittleEndian.getInt(header, 8);
            int checksum = LittleEndian.getInt(header, 12);
            boolean compressed = signature == CompressedRTF.COMPRESSED_SIGNATURE_INT;
            if (!compressed
                    && (signature != CompressedRTF.UNCOMPRESSED_SIGNATURE_INT
                            || checksum != 0
                            || length != entry.getSize() - HEADER_SIZE)) {
                throw refuse(INVALID_CONTENT);
            }
            // Reserve all advertised octets before POI starts. No additional output is retained.
            collector.budget().consumeExpandedBytes(length);
            if (length > CompressedRTF.getMaxRecordLength() || length > Integer.MAX_VALUE - MAXIMUM_PADDING) {
                throw refuse(COMPLEXITY_LIMIT);
            }
            RichTextBody sink = new RichTextBody(collector, length);
            Contents contents = new Contents(stream, collector);
            CompressedRTF decoder = new CompressedRTF();
            try (InputStream frame = new SequenceInputStream(new ByteArrayInputStream(header), contents)) {
                decoder.decompress(frame, sink);
                if (contents.count != entry.getSize() - HEADER_SIZE
                        || (compressed && checksum != contents.checksum)
                        || decoder.getDeCompressedSize() != length
                        || sink.count < length
                        || sink.count - length > (compressed ? MAXIMUM_PADDING : 0)) {
                    throw refuse(INVALID_CONTENT);
                }
            } catch (RecordFormatException malformed) {
                throw refuse(INVALID_CONTENT);
            }
            if (collector.reading()) {
                collector.body(new MailReading.Body(MailReading.Representation.RTF, sink.text.toString()));
            }
        }
    }

    @Override
    public void write(int value) {
        if (count % MailText.CHUNK_SIZE == 0) collector.check();
        if (count++ >= length || !collector.reading()) return;
        char character = (char) (value & 255);
        remainingOutput = MailText.debit(remainingOutput, character);
        text.append(character);
    }

    // The compressed format uses a zero seed and no final complement.
    private static final class Contents extends FilterInputStream {
        private static final int[] TABLE = table();
        private final MailCollector collector;
        private int checksum;
        private int count;

        private Contents(InputStream stream, MailCollector collector) {
            super(stream);
            this.collector = collector;
        }

        private static int[] table() {
            int[] values = new int[256];
            for (int index = 0; index < values.length; index++) {
                int value = index;
                for (int bit = 0; bit < Byte.SIZE; bit++) {
                    value = (value >>> 1) ^ ((value & 1) == 0 ? 0 : 0xedb88320);
                }
                values[index] = value;
            }
            return values;
        }

        private void accept(int value) {
            if (count++ % MailText.CHUNK_SIZE == 0) collector.check();
            checksum = (checksum >>> 8) ^ TABLE[(checksum ^ value) & 255];
        }

        @Override
        public int read() throws IOException {
            int value = in.read();
            if (value >= 0) accept(value);
            return value;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            int received = in.read(bytes, offset, length);
            for (int index = 0; index < received; index++) accept(bytes[offset + index]);
            return received;
        }
    }
}
