package org.libprunus.json;

import java.util.ArrayDeque;
import org.jspecify.annotations.Nullable;

final class ReadOrigins {

    private static final int BLOCK_CAPACITY = 256;

    private final ArrayDeque<CoordinateBlock> coordinates = new ArrayDeque<>();
    private final ArrayDeque<WhitespaceBlock> whitespace = new ArrayDeque<>();
    private final ReadQuotedOrigins quotes = new ReadQuotedOrigins();
    private int baseOffset;
    private int baseLine = 1;
    private int baseColumn = 1;
    private int offset;
    private int line = 1;
    private int column = 1;
    private int previousCodePoint = -1;
    private int whitespaceStart = -1;

    ReadOrigins() {}

    long offset() {
        return offset;
    }

    void acceptCodePoint(int codePoint, long byteEnd) {
        if (JsonLexical.isWhitespace(codePoint)) {
            if (whitespaceStart < 0) {
                whitespaceStart = offset;
            }
        } else if (whitespaceStart >= 0) {
            addWhitespace();
            whitespaceStart = -1;
        }
        quotes.acceptCodePoint(codePoint, offset, byteEnd);
        if (codePoint == '\r' || codePoint == '\n') {
            if (codePoint != '\n' || previousCodePoint != '\r') {
                line++;
            }
            column = 1;
            offset++;
            addCoordinate();
        } else {
            if (codePoint > Character.MAX_VALUE) {
                offset++;
                addCoordinate();
            }
            offset++;
            column++;
        }
        previousCodePoint = codePoint;
    }

    void endDecodedInput() {
        quotes.invalidate();
    }

    LineColumn position(long utf16Offset) {
        int target = Math.toIntExact(utf16Offset);
        int anchorOffset = baseOffset;
        int anchorLine = baseLine;
        int anchorColumn = baseColumn;
        for (CoordinateBlock block : coordinates) {
            int index = block.lastAtOrBefore(target);
            if (index < 0) {
                break;
            }
            anchorOffset = block.offsets[index];
            anchorLine = block.lines[index];
            anchorColumn = block.columns[index];
            if (index + 1 < block.size) {
                break;
            }
        }
        long sourceLine = anchorLine;
        long sourceColumn = anchorColumn + (long) target - anchorOffset;
        return new LineColumn(sourceLine, sourceColumn);
    }

    long firstNonWhitespaceFrom(long utf16Offset) {
        int target = Math.toIntExact(utf16Offset);
        for (WhitespaceBlock block : whitespace) {
            int index = block.lastAtOrBefore(target);
            if (index < 0) {
                break;
            }
            int end = block.endOffsets[index];
            if (end > target) {
                return end;
            }
            if (index + 1 < block.size) {
                return target;
            }
        }
        return whitespaceStart >= 0 && target >= whitespaceStart ? offset : target;
    }

    @Nullable
    ReadFault quotedFault(long openingQuoteOffset) {
        return quotes.faultAt(openingQuoteOffset);
    }

    @Nullable
    ReadFault firstQuotedFaultBefore(long utf16Offset) {
        return quotes.firstFaultBefore(utf16Offset);
    }

    long firstQuotedOpeningOffset() {
        return quotes.firstOpeningQuoteOffset();
    }

    long firstQuotedByteStart() {
        return quotes.firstByteStart();
    }

    long firstQuotedByteEnd() {
        return quotes.firstByteEnd();
    }

    void discardFirstQuotedSpan() {
        quotes.discardFirstSpan();
    }

    void discardBefore(long utf16Offset) {
        while (!coordinates.isEmpty()) {
            CoordinateBlock block = coordinates.element();
            int last = block.size - 1;
            if (block.offsets[last] > utf16Offset || coordinates.size() == 1 && !block.isFull()) {
                break;
            }
            coordinates.removeFirst();
            baseOffset = block.offsets[last];
            baseLine = block.lines[last];
            baseColumn = block.columns[last];
        }
        while (!whitespace.isEmpty()) {
            WhitespaceBlock block = whitespace.element();
            if (block.endOffsets[block.size - 1] > utf16Offset || whitespace.size() == 1 && !block.isFull()) {
                break;
            }
            whitespace.removeFirst();
        }
        quotes.discardBefore(utf16Offset);
    }

    void clear() {
        coordinates.clear();
        whitespace.clear();
        quotes.clear();
    }

    private void addCoordinate() {
        CoordinateBlock block = coordinates.peekLast();
        if (block == null || block.isFull()) {
            block = new CoordinateBlock();
            coordinates.addLast(block);
        }
        int index = block.size++;
        block.offsets[index] = offset;
        block.lines[index] = line;
        block.columns[index] = column;
    }

    private void addWhitespace() {
        WhitespaceBlock block = whitespace.peekLast();
        if (block == null || block.isFull()) {
            block = new WhitespaceBlock();
            whitespace.addLast(block);
        }
        int index = block.size++;
        block.offsets[index] = whitespaceStart;
        block.endOffsets[index] = offset;
    }

    private abstract static sealed class OffsetBlock permits CoordinateBlock, WhitespaceBlock {

        final int[] offsets = new int[BLOCK_CAPACITY];
        int size;

        final boolean isFull() {
            return size == BLOCK_CAPACITY;
        }

        final int lastAtOrBefore(int target) {
            if (offsets[size - 1] <= target) {
                return size - 1;
            }
            int low = 0;
            int high = size;
            while (low < high) {
                int middle = (low + high) >>> 1;
                if (offsets[middle] <= target) {
                    low = middle + 1;
                } else {
                    high = middle;
                }
            }
            return low - 1;
        }
    }

    private static final class CoordinateBlock extends OffsetBlock {

        private final int[] lines = new int[BLOCK_CAPACITY];
        private final int[] columns = new int[BLOCK_CAPACITY];
    }

    private static final class WhitespaceBlock extends OffsetBlock {

        private final int[] endOffsets = new int[BLOCK_CAPACITY];
    }
}
