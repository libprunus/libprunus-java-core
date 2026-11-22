package org.libprunus.file;

import java.io.FilterReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.io.Reader;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

public final class TextFileDetector implements StreamingFileContentDetector {
    @Override
    public FileInspectionResult inspect(Path file, FileInspectionBudget budget) throws IOException {
        try (FileInspectionInput input = new FileInspectionInput(file, budget)) {
            return inspect(input.stream(), budget);
        }
    }

    @Override
    public FileInspectionResult inspect(InputStream content, FileInspectionBudget budget) throws IOException {
        try (Reader reader = reader(content)) {
            char[] buffer = new char[4096];
            while (reader.read(buffer) >= 0) {}
            return FileInspectionResult.MATCH;
        } catch (CharacterCodingException | InvalidText malformed) {
            return FileInspectionResult.MISMATCH;
        }
    }

    static Reader reader(InputStream input) throws IOException {
        PushbackInputStream stream = new PushbackInputStream(input, 3);
        byte[] prefix = new byte[3];
        int count = stream.readNBytes(prefix, 0, prefix.length);
        Charset charset = StandardCharsets.UTF_8;
        int consumed = 0;
        if (hasUtf8Signature(prefix, count)) {
            consumed = 3;
        } else if (count >= 2 && (prefix[0] & 255) == 255 && (prefix[1] & 255) == 254) {
            charset = StandardCharsets.UTF_16LE;
            consumed = 2;
        } else if (count >= 2 && (prefix[0] & 255) == 254 && (prefix[1] & 255) == 255) {
            charset = StandardCharsets.UTF_16BE;
            consumed = 2;
        }
        stream.unread(prefix, consumed, count - consumed);
        return decoding(stream, charset);
    }

    static Reader utf8Reader(InputStream input) throws IOException {
        PushbackInputStream stream = new PushbackInputStream(input, 3);
        byte[] prefix = new byte[3];
        int count = stream.readNBytes(prefix, 0, prefix.length);
        int consumed = hasUtf8Signature(prefix, count) ? 3 : 0;
        stream.unread(prefix, consumed, count - consumed);
        return decoding(stream, StandardCharsets.UTF_8);
    }

    private static boolean hasUtf8Signature(byte[] prefix, int count) {
        return count >= 3 && (prefix[0] & 255) == 239 && (prefix[1] & 255) == 187 && (prefix[2] & 255) == 191;
    }

    private static Reader decoding(InputStream stream, Charset charset) {
        return new FilterReader(new InputStreamReader(
                stream,
                charset.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT))) {
            @Override
            public int read() throws IOException {
                int value = super.read();
                if (value == 0) throw new InvalidText();
                return value;
            }

            @Override
            public int read(char[] characters, int offset, int length) throws IOException {
                int count = super.read(characters, offset, length);
                for (int index = 0; index < count; index++) {
                    if (characters[offset + index] == 0) throw new InvalidText();
                }
                return count;
            }
        };
    }

    static final class InvalidText extends IOException {}
}
