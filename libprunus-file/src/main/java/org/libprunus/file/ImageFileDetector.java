package org.libprunus.file;

import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Iterator;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStreamImpl;
import org.jspecify.annotations.Nullable;

public final class ImageFileDetector implements FileContentDetector {
    public enum Kind {
        PNG,
        JPEG
    }

    private static final byte[] PNG_SIGNATURE = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
    private final Kind kind;

    public ImageFileDetector(Kind kind) {
        this.kind = kind;
    }

    @Override
    public FileInspectionResult inspect(Path file, FileInspectionBudget budget) throws IOException {
        budget.enterContainer();
        try (FileInspectionInput input = new FileInspectionInput(file, budget)) {
            byte[] signature = new byte[8];
            if (input.size() < signature.length) return FileInspectionResult.MISMATCH;
            input.readFully(0, signature, 0, signature.length);
            boolean matches = switch (kind) {
                case PNG -> Arrays.equals(signature, PNG_SIGNATURE);
                case JPEG -> (signature[0] & 255) == 255 && (signature[1] & 255) == 216 && (signature[2] & 255) == 255;
            };
            if (!matches) return FileInspectionResult.MISMATCH;
            try (InspectionImageStream stream = new InspectionImageStream(input)) {
                Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
                boolean available = readers.hasNext();
                stream.requireReadable();
                if (!available) return FileInspectionResult.MISMATCH;
                ImageReader reader = readers.next();
                try {
                    reader.setInput(stream, false, true);
                    if (!dimensions(reader, stream)) return FileInspectionResult.MISMATCH;
                    boolean complete = switch (kind) {
                        case PNG -> png(input, budget);
                        case JPEG -> jpeg(input, budget);
                    };
                    return complete ? FileInspectionResult.MATCH : FileInspectionResult.MISMATCH;
                } finally {
                    reader.dispose();
                }
            }
        } catch (EOFException malformed) {
            return FileInspectionResult.MISMATCH;
        } finally {
            budget.leaveContainer();
        }
    }

    private static boolean dimensions(ImageReader reader, InspectionImageStream stream) throws IOException {
        try {
            return reader.getWidth(0) > 0 && reader.getHeight(0) > 0;
        } catch (IOException malformed) {
            stream.requireReadable();
            for (Throwable cause = malformed; cause != null; cause = cause.getCause()) {
                if (cause instanceof FileInspectionBudget.Exceeded exhausted) throw exhausted;
            }
            return false;
        }
    }

    private static boolean png(FileInspectionInput input, FileInspectionBudget budget) throws IOException {
        byte[] header = new byte[8];
        byte[] buffer = new byte[4096];
        byte[] checksum = new byte[4];
        CRC32 crc = new CRC32();
        PngStage stage = PngStage.START;
        long dataBytes = 0;
        long offset = 8;
        while (offset < input.size()) {
            budget.consumeMember();
            budget.consumeWork();
            if (input.size() - offset < 12) return false;
            input.readFully(offset, header, 0, header.length);
            long length = bigEndianUnsignedInt(header, 0);
            if (length > Integer.MAX_VALUE || length > input.size() - offset - 12) return false;
            PngChunk chunk = switch ((int) bigEndianUnsignedInt(header, 4)) {
                case 0x49484452 -> PngChunk.HEADER;
                case 0x49444154 -> PngChunk.DATA;
                case 0x49454e44 -> PngChunk.END;
                default -> PngChunk.OTHER;
            };
            crc.reset();
            crc.update(header, 4, 4);
            long position = offset + 8;
            long remaining = length;
            while (remaining > 0) {
                int count = (int) Math.min(buffer.length, remaining);
                input.readFully(position, buffer, 0, count);
                crc.update(buffer, 0, count);
                position += count;
                remaining -= count;
            }
            input.readFully(position, checksum, 0, checksum.length);
            if (crc.getValue() != bigEndianUnsignedInt(checksum, 0)) return false;
            long end = position + checksum.length;
            switch (chunk) {
                case HEADER -> {
                    if (offset != 8 || length != 13) return false;
                    stage = PngStage.BEFORE_DATA;
                }
                case DATA -> {
                    switch (stage) {
                        case START, AFTER_DATA -> {
                            return false;
                        }
                        case BEFORE_DATA, DATA -> stage = PngStage.DATA;
                    }
                    dataBytes += length;
                }
                case END -> {
                    return switch (stage) {
                        case START, BEFORE_DATA -> false;
                        case DATA, AFTER_DATA -> length == 0 && dataBytes > 0 && end == input.size();
                    };
                }
                case OTHER -> {
                    switch (stage) {
                        case START -> {
                            return false;
                        }
                        case BEFORE_DATA -> {}
                        case DATA, AFTER_DATA -> stage = PngStage.AFTER_DATA;
                    }
                }
            }
            offset = end;
        }
        return false;
    }

    private static boolean jpeg(FileInspectionInput input, FileInspectionBudget budget) throws IOException {
        JpegCursor cursor = new JpegCursor(input, budget);
        cursor.skip(2);
        int marker = cursor.marker();
        JpegStage stage = JpegStage.BEFORE_SCAN;
        while (true) {
            budget.consumeMember();
            budget.consumeWork();
            switch (marker) {
                case 0xd8, 0x00 -> {
                    return false;
                }
                case 0xd9 -> {
                    return switch (stage) {
                        case BEFORE_SCAN -> false;
                        case AFTER_SCAN -> cursor.entropyBytes > 0 && cursor.position == input.size();
                    };
                }
                case 0xd0, 0xd1, 0xd2, 0xd3, 0xd4, 0xd5, 0xd6, 0xd7 -> {
                    return false;
                }
                case 0x01 -> marker = cursor.marker();
                default -> {
                    int length = (cursor.next() << 8) | cursor.next();
                    if (length < 2 || length - 2 > input.size() - cursor.position) return false;
                    cursor.skip(length - 2);
                    if (marker == 0xda || marker == 0xdc && stage == JpegStage.AFTER_SCAN) {
                        stage = JpegStage.AFTER_SCAN;
                        marker = cursor.scan();
                    } else {
                        marker = cursor.marker();
                    }
                }
            }
        }
    }

    private static long bigEndianUnsignedInt(byte[] bytes, int offset) {
        return ((long) (bytes[offset] & 255) << 24)
                | ((long) (bytes[offset + 1] & 255) << 16)
                | ((long) (bytes[offset + 2] & 255) << 8)
                | (bytes[offset + 3] & 255);
    }

    private enum PngChunk {
        HEADER,
        DATA,
        END,
        OTHER
    }

    private enum PngStage {
        START,
        BEFORE_DATA,
        DATA,
        AFTER_DATA
    }

    private enum JpegStage {
        BEFORE_SCAN,
        AFTER_SCAN
    }

    private static final class JpegCursor {
        private final FileInspectionInput input;
        private final FileInspectionBudget budget;
        private final byte[] buffer = new byte[4096];
        private int index;
        private int length;
        private long position;
        private long entropyBytes;

        JpegCursor(FileInspectionInput input, FileInspectionBudget budget) {
            this.input = input;
            this.budget = budget;
        }

        int next() throws IOException {
            budget.consumeWork();
            if (index == length) {
                length = input.read(position, buffer, 0, buffer.length);
                index = 0;
                if (length < 0) throw new EOFException("JPEG structure is incomplete");
            }
            position++;
            return buffer[index++] & 255;
        }

        void skip(int count) throws IOException {
            for (int skipped = 0; skipped < count; skipped++) next();
        }

        int marker() throws IOException {
            if (next() != 255) throw new EOFException("JPEG marker is incomplete");
            int value;
            do {
                value = next();
            } while (value == 255);
            return value;
        }

        int scan() throws IOException {
            while (true) {
                int value = next();
                if (value != 255) {
                    entropyBytes++;
                    continue;
                }
                do {
                    value = next();
                } while (value == 255);
                if (value == 0) entropyBytes++;
                else if (value != 0x01 && (value < 0xd0 || value > 0xd7)) return value;
            }
        }
    }

    private static final class InspectionImageStream extends ImageInputStreamImpl {
        private final FileInspectionInput input;
        private final byte[] single = new byte[1];
        private @Nullable IOException failure;

        InspectionImageStream(FileInspectionInput input) {
            this.input = input;
        }

        @Override
        public int read() throws IOException {
            return read(single, 0, 1) < 0 ? -1 : single[0] & 255;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            checkClosed();
            bitOffset = 0;
            int count;
            try {
                count = input.read(streamPos, bytes, offset, length);
            } catch (IOException unreadable) {
                failure = unreadable;
                throw unreadable;
            }
            if (count > 0) streamPos += count;
            return count;
        }

        void requireReadable() throws IOException {
            if (failure != null && !(failure instanceof EOFException)) throw failure;
        }

        @Override
        public long length() {
            return input.size();
        }
    }
}
