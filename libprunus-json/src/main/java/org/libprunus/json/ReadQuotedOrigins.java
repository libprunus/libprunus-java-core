package org.libprunus.json;

import java.util.ArrayDeque;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;

final class ReadQuotedOrigins {

    private static final int SPAN_WIDTH = 3;

    private enum Quoting {
        OUTSIDE,
        TEXT,
        ESCAPE,
        HEX,
        INVALID
    }

    private record QuotedFault(long openingQuoteOffset, ReadFault fault) {}

    private final ArrayDeque<QuotedFault> quotedFaults = new ArrayDeque<>();
    private long[] spans = new long[0];
    private int spanHead;
    private int spanTail;
    private long openingQuoteOffset;
    private long openingByteOffset;
    private long escapeOffset;
    private int hexValue;
    private int hexRemaining;
    private int highSurrogate = -1;
    private long highSurrogateOffset;
    private Quoting quoting = Quoting.OUTSIDE;
    private @Nullable ReadFault activeFault;

    boolean acceptCodePoint(int codePoint, long sourceOffset, long byteEnd) {
        return switch (quoting) {
            case OUTSIDE -> {
                if (codePoint == JsonLexical.QUOTE) {
                    openingQuoteOffset = sourceOffset;
                    openingByteOffset = byteEnd - 1;
                    quoting = Quoting.TEXT;
                }
                yield false;
            }
            case TEXT -> {
                if (codePoint == JsonLexical.QUOTE) {
                    closeQuote(byteEnd);
                } else if (codePoint == JsonLexical.BACKSLASH) {
                    escapeOffset = sourceOffset;
                    quoting = Quoting.ESCAPE;
                } else if (codePoint < JsonLexical.MINIMUM_UNESCAPED_CODE_POINT) {
                    invalidate();
                } else {
                    yield acceptQuotedCodePoint(codePoint, sourceOffset);
                }
                yield false;
            }
            case ESCAPE -> acceptEscape(codePoint);
            case HEX -> acceptHexDigit(codePoint);
            case INVALID -> false;
        };
    }

    void invalidate() {
        if (quoting != Quoting.OUTSIDE) {
            resolveHighSurrogate();
            quoting = Quoting.INVALID;
        }
    }

    boolean decodedBoundary() {
        return quoting == Quoting.TEXT && highSurrogate < 0;
    }

    long firstOpeningQuoteOffset() {
        return spanHead == spanTail ? -1 : spans[spanHead];
    }

    long firstByteStart() {
        requireSpan();
        return spans[spanHead + 1];
    }

    long firstByteEnd() {
        requireSpan();
        return spans[spanHead + 2];
    }

    void discardFirstSpan() {
        requireSpan();
        spanHead += SPAN_WIDTH;
        if (spanHead == spanTail) {
            spanHead = 0;
            spanTail = 0;
        }
    }

    @Nullable
    ReadFault faultAt(long openingQuoteOffset) {
        QuotedFault first = quotedFaults.peekFirst();
        if (first != null && first.openingQuoteOffset() == openingQuoteOffset) {
            return first.fault();
        }
        if (quoting != Quoting.OUTSIDE && this.openingQuoteOffset == openingQuoteOffset) {
            return activeFault;
        }
        return null;
    }

    @Nullable
    ReadFault firstFaultBefore(long sourceOffset) {
        QuotedFault first = quotedFaults.peekFirst();
        ReadFault fault = first == null ? activeFault : first.fault();
        return fault != null && fault.utf16Offset() < sourceOffset ? fault : null;
    }

    void discardBefore(long sourceOffset) {
        while (!quotedFaults.isEmpty() && quotedFaults.element().openingQuoteOffset() < sourceOffset) {
            quotedFaults.removeFirst();
        }
    }

    void clear() {
        quotedFaults.clear();
        spanHead = 0;
        spanTail = 0;
        activeFault = null;
    }

    private void closeQuote(long byteEnd) {
        resolveHighSurrogate();
        ReadFault fault = activeFault;
        if (fault != null) {
            quotedFaults.addLast(new QuotedFault(openingQuoteOffset, fault));
        }
        appendSpan(openingQuoteOffset, openingByteOffset, byteEnd);
        activeFault = null;
        quoting = Quoting.OUTSIDE;
    }

    private boolean acceptEscape(int codePoint) {
        return switch (codePoint) {
            case JsonLexical.UNICODE_ESCAPE -> {
                hexValue = 0;
                hexRemaining = 4;
                quoting = Quoting.HEX;
                yield false;
            }
            case JsonLexical.QUOTE,
                    JsonLexical.BACKSLASH,
                    JsonLexical.SOLIDUS,
                    JsonLexical.BACKSPACE_ESCAPE,
                    JsonLexical.FORM_FEED_ESCAPE,
                    JsonLexical.LINE_FEED_ESCAPE,
                    JsonLexical.CARRIAGE_RETURN_ESCAPE,
                    JsonLexical.TAB_ESCAPE -> {
                resolveHighSurrogate();
                quoting = Quoting.TEXT;
                yield activeFault == null;
            }
            default -> {
                invalidate();
                yield false;
            }
        };
    }

    private boolean acceptHexDigit(int codePoint) {
        int digit = hexDigit(codePoint);
        if (digit < 0) {
            invalidate();
            return false;
        }
        hexValue = (hexValue << 4) | digit;
        if (--hexRemaining != 0) {
            return false;
        }
        boolean decoded = acceptQuotedCodePoint(hexValue, escapeOffset);
        quoting = Quoting.TEXT;
        return decoded;
    }

    private boolean acceptQuotedCodePoint(int codePoint, long sourceOffset) {
        if (activeFault != null) {
            return false;
        }
        if (highSurrogate >= 0
                && codePoint >= Character.MIN_LOW_SURROGATE
                && codePoint <= Character.MAX_LOW_SURROGATE) {
            int combined = Character.toCodePoint((char) highSurrogate, (char) codePoint);
            highSurrogate = -1;
            return acceptScalar(combined, highSurrogateOffset);
        }
        resolveHighSurrogate();
        if (activeFault != null) {
            return false;
        }
        if (codePoint >= Character.MIN_HIGH_SURROGATE && codePoint <= Character.MAX_HIGH_SURROGATE) {
            highSurrogate = codePoint;
            highSurrogateOffset = sourceOffset;
            return false;
        }
        return acceptScalar(codePoint, sourceOffset);
    }

    private void resolveHighSurrogate() {
        if (highSurrogate >= 0) {
            acceptScalar(highSurrogate, highSurrogateOffset);
            highSurrogate = -1;
        }
    }

    private boolean acceptScalar(int codePoint, long sourceOffset) {
        JsonUnicode.Fault fault = JsonUnicode.fault(codePoint);
        if (fault == null) {
            return true;
        }
        if (activeFault == null) {
            activeFault = new ReadFault(fault.kind(), sourceOffset);
        }
        return false;
    }

    private void appendSpan(long sourceStart, long byteStart, long byteEnd) {
        if (spans.length - spanTail < SPAN_WIDTH) {
            if (spanHead != 0) {
                System.arraycopy(spans, spanHead, spans, 0, spanTail - spanHead);
                spanTail -= spanHead;
                spanHead = 0;
            } else {
                spans = Arrays.copyOf(spans, Math.max(24, spans.length * 2));
            }
        }
        spans[spanTail++] = sourceStart;
        spans[spanTail++] = byteStart;
        spans[spanTail++] = byteEnd;
    }

    private void requireSpan() {
        if (spanHead == spanTail) {
            throw new IllegalStateException("quoted source span is unavailable");
        }
    }

    private static int hexDigit(int codePoint) {
        if (codePoint >= '0' && codePoint <= '9') {
            return codePoint - '0';
        }
        if (codePoint >= 'a' && codePoint <= 'f') {
            return codePoint - 'a' + 10;
        }
        return codePoint >= 'A' && codePoint <= 'F' ? codePoint - 'A' + 10 : -1;
    }
}
