package org.libprunus.file;

import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.regex.Pattern;

public final class PdfFileDetector implements FileContentDetector {
    private static final Pattern HEADER = Pattern.compile("%PDF-(?:1\\.[0-7]|2\\.0)[\\r\\n]");
    private static final Pattern OBJECT =
            Pattern.compile("[0-9]+[ \\t\\r\\n]+[0-9]+[ \\t\\r\\n]+obj(?:[ \\t\\r\\n/<].*)?", Pattern.DOTALL);

    @Override
    public FileInspectionResult inspect(Path file, FileInspectionBudget budget) throws IOException {
        try (FileInspectionInput input = new FileInspectionInput(file, budget)) {
            if (input.size() < 20) return FileInspectionResult.MISMATCH;
            byte[] header = new byte[9];
            input.readFully(0, header, 0, header.length);
            if (!HEADER.matcher(new String(header, StandardCharsets.ISO_8859_1)).matches()) {
                return FileInspectionResult.MISMATCH;
            }
            Backward footer = new Backward(input, budget);
            footer.whitespace();
            if (!footer.literal("%%EOF")) return FileInspectionResult.MISMATCH;
            if (!footer.lineBoundary()) return FileInspectionResult.MISMATCH;
            long numberEnd = footer.position;
            while (footer.peek() >= '0' && footer.peek() <= '9') footer.previous();
            long numberStart = footer.position + 1;
            long digits = numberEnd - numberStart + 1;
            if (digits < 1
                    || digits > 19
                    || !footer.lineBoundary()
                    || !footer.literal("startxref")
                    || !footer.lineBoundary()) {
                return FileInspectionResult.MISMATCH;
            }
            long offset = 0;
            for (long index = numberStart; index <= numberEnd; index++) {
                int digit = footer.at(index) - '0';
                if (offset > (Long.MAX_VALUE - digit) / 10) return FileInspectionResult.MISMATCH;
                offset = offset * 10 + digit;
            }
            if (offset < 9 || offset >= footer.position) return FileInspectionResult.MISMATCH;
            byte[] target = new byte[(int) Math.min(96, input.size() - offset)];
            input.readFully(offset, target, 0, target.length);
            String beginning = new String(target, StandardCharsets.ISO_8859_1);
            boolean crossReference =
                    beginning.startsWith("xref") && beginning.length() > 4 && whitespace(beginning.charAt(4));
            return crossReference || OBJECT.matcher(beginning).matches()
                    ? FileInspectionResult.MATCH
                    : FileInspectionResult.MISMATCH;
        } catch (EOFException malformed) {
            return FileInspectionResult.MISMATCH;
        }
    }

    private static boolean whitespace(int value) {
        return value == 0 || value == 9 || value == 10 || value == 12 || value == 13 || value == 32;
    }

    private static final class Backward {
        private final FileInspectionInput input;
        private final FileInspectionBudget budget;
        private final byte[] buffer = new byte[4096];
        private long start = -1;
        private int length;
        private long position;

        Backward(FileInspectionInput input, FileInspectionBudget budget) {
            this.input = input;
            this.budget = budget;
            position = input.size() - 1;
        }

        int at(long offset) throws IOException {
            if (offset < 0) return -1;
            if (start < 0 || offset < start || offset - start >= length) {
                start = Math.max(0, offset - buffer.length + 1);
                length = (int) Math.min(buffer.length, input.size() - start);
                input.readFully(start, buffer, 0, length);
            }
            return buffer[(int) (offset - start)] & 255;
        }

        int peek() throws IOException {
            return at(position);
        }

        void previous() {
            budget.consumeWork();
            position--;
        }

        boolean whitespace() throws IOException {
            long before = position;
            while (PdfFileDetector.whitespace(peek())) previous();
            return before != position;
        }

        boolean lineBoundary() throws IOException {
            boolean lineBreak = false;
            while (PdfFileDetector.whitespace(peek())) {
                lineBreak |= peek() == 10 || peek() == 13;
                previous();
            }
            return lineBreak;
        }

        boolean literal(String value) throws IOException {
            for (int index = value.length() - 1; index >= 0; index--) {
                if (peek() != value.charAt(index)) return false;
                previous();
            }
            return position < 0 || PdfFileDetector.whitespace(peek());
        }
    }
}
