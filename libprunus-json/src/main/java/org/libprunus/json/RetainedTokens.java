package org.libprunus.json;

import java.util.Arrays;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonRefusal.Operation;
import org.libprunus.json.JsonRefusal.Rule;

final class RetainedTokens {

    private record Row(JsonToken token, @Nullable String text, LineColumn position, long sourceStart, long sourceEnd) {}

    private enum State {
        CAPTURING,
        SEALED
    }

    private final JsonLimits limits;
    private final Bytes input;
    private final int rowLimit;
    private int remainingTextUnits;
    private @Nullable Row[] rows = new Row[0];
    private int[] endpoints = new int[0];
    private int size;
    private int openIndex = -1;
    private int depth;
    private State state = State.CAPTURING;

    RetainedTokens(JsonLimits limits, Bytes input) {
        this.limits = limits;
        this.input = input;
        rowLimit = Math.toIntExact(limits.maxWrittenCodePoints());
        remainingTextUnits = limits.maximumUtf16Units();
    }

    void append(JsonToken token, @Nullable String text, LineColumn position, long sourceStart, long sourceEnd) {
        int units = text == null ? 0 : text.length();
        if (state != State.CAPTURING) {
            JsonRefusal.log(Rule.RETENTION_STATE, Operation.RETAIN_VALUE);
            throw new IllegalStateException("retained token is outside the capture bounds");
        }
        if (size == rowLimit) {
            JsonRefusal.log(Rule.TOKEN_COUNT, Operation.RETAIN_VALUE);
            throw new IllegalStateException("retained token is outside the capture bounds");
        }
        if (units > remainingTextUnits) {
            JsonRefusal.log(Rule.UTF16_LENGTH, Operation.RETAIN_VALUE);
            throw new IllegalStateException("retained token is outside the capture bounds");
        }
        boolean opens = token == JsonToken.START_ARRAY || token == JsonToken.START_OBJECT;
        boolean closes = token == JsonToken.END_ARRAY || token == JsonToken.END_OBJECT;
        if (opens && !limits.permitsContainerAtDepth(depth)) {
            JsonRefusal.log(Rule.NESTING_DEPTH, Operation.RETAIN_VALUE);
            throw new IllegalStateException("retained container is outside the capture bounds");
        }
        if (closes && openIndex < 0) {
            JsonRefusal.log(Rule.JSON_SYNTAX, Operation.RETAIN_VALUE);
            throw new IllegalStateException("retained container is outside the capture bounds");
        }
        if (size == rows.length) {
            int capacity = (int) Math.min(rowLimit, Math.max(16L, 2L * size));
            rows = Arrays.copyOf(rows, capacity);
            endpoints = Arrays.copyOf(endpoints, capacity);
        }
        if (opens) {
            endpoints[size] = openIndex;
            openIndex = size;
            depth++;
        } else {
            endpoints[size] = size;
            if (closes) {
                int parent = endpoints[openIndex];
                endpoints[openIndex] = size;
                openIndex = parent;
                depth--;
            }
        }
        rows[size++] = new Row(token, text, position, sourceStart, sourceEnd);
        remainingTextUnits -= units;
    }

    RetainedRange seal() {
        if (state != State.CAPTURING || size == 0 || depth != 0) {
            throw new IllegalStateException("retained value is incomplete");
        }
        state = State.SEALED;
        return new RetainedRange(this, 0);
    }

    JsonToken token(int index) {
        return row(index).token();
    }

    String text(int index) {
        String text = row(index).text();
        if (text == null) {
            throw new IllegalStateException("token has no text");
        }
        return text;
    }

    LineColumn position(int index) {
        return row(index).position();
    }

    @Nullable
    JsonStringSpan stringSpan(int index) {
        Row current = row(index);
        return current.sourceStart() < 0 ? null : new JsonStringSpan(input, current.sourceStart(), current.sourceEnd());
    }

    int endIndex(int valueStartIndex) {
        return endpoints[valueStartIndex];
    }

    private Row row(int index) {
        if (index < 0 || index >= size) {
            throw new IllegalStateException("cursor has no current token");
        }
        return Objects.requireNonNull(rows[index]);
    }
}
