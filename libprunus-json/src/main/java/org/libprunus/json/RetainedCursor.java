package org.libprunus.json;

import org.jspecify.annotations.Nullable;

final class RetainedCursor implements JsonCursor.Delegate {

    private final RetainedTokens tokens;
    private final int firstIndex;
    private final int lastIndex;
    private int index;

    RetainedCursor(RetainedRange range) {
        tokens = range.tokens();
        firstIndex = range.firstIndex();
        lastIndex = tokens.endIndex(firstIndex);
        index = firstIndex - 1;
    }

    @Override
    public boolean next() {
        if (index == lastIndex) {
            return false;
        }
        index++;
        return true;
    }

    @Override
    public JsonToken token() {
        return tokens.token(currentIndex());
    }

    @Override
    public String text() {
        return tokens.text(currentIndex());
    }

    @Override
    public LineColumn position() {
        return tokens.position(currentIndex());
    }

    @Override
    public @Nullable JsonStringSpan stringSpan() {
        return index < firstIndex ? null : tokens.stringSpan(index);
    }

    @Override
    public boolean skipValue() {
        if (JsonCursor.isOpeningValueToken(token())) {
            index = tokens.endIndex(index);
        }
        return true;
    }

    @Override
    public RetainedRange retainValue() {
        int start = currentIndex();
        skipValue();
        return new RetainedRange(tokens, start);
    }

    private int currentIndex() {
        if (index < firstIndex) {
            throw new IllegalStateException("cursor has no current token");
        }
        return index;
    }
}
