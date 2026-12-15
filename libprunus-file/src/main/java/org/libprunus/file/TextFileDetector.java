package org.libprunus.file;

import java.io.FilterReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Path;

public final class TextFileDetector implements StreamingFileContentDetector {
    public TextFileDetector() {}

    @Override
    public FileInspectionResult inspect(Path file, FileInspectionBudget budget) throws IOException {
        try (FileInspectionInput input = new FileInspectionInput(file, budget)) {
            try (Reader reader = reader(input.stream())) {
                return inspectText(reader);
            } catch (CharacterCodingException malformed) {
                return FileInspectionResult.MISMATCH;
            }
        }
    }

    @Override
    public FileInspectionResult inspect(InputStream content, FileInspectionBudget budget) throws IOException {
        try (Reader reader = reader(budget.expandedStream(content));
                content) {
            return inspectText(reader);
        } catch (CharacterCodingException malformed) {
            return FileInspectionResult.MISMATCH;
        }
    }

    private static FileInspectionResult inspectText(Reader reader) throws IOException {
        char[] buffer = new char[4096];
        while (reader.read(buffer) >= 0) {}
        return FileInspectionResult.MATCH;
    }

    static Reader reader(InputStream input) throws IOException {
        return TextFileDecoding.reader(input, TextFileDecoding.Encoding.UTF8_OR_UTF16);
    }

    static Reader utf8Reader(InputStream input) throws IOException {
        return withoutNul(TextFileDecoding.reader(input, TextFileDecoding.Encoding.UTF8));
    }

    private static Reader withoutNul(Reader reader) {
        return new FilterReader(reader) {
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
