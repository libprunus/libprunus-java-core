package org.libprunus.json;

import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;

public final class JsonCursor {

    sealed interface Delegate permits OnlineTokens, RetainedCursor {

        boolean next();

        JsonToken token();

        String text();

        LineColumn position();

        boolean skipValue();

        @Nullable
        RetainedRange retainValue();

        @Nullable
        JsonStringSpan stringSpan();
    }

    private final Delegate delegate;

    private JsonCursor(Delegate delegate) {
        this.delegate = delegate;
    }

    static JsonCursor online(OnlineTokens tokens) {
        return new JsonCursor(tokens);
    }

    static JsonCursor retained(RetainedCursor tokens) {
        return new JsonCursor(tokens);
    }

    public boolean next() {
        return delegate.next();
    }

    public JsonToken token() {
        return delegate.token();
    }

    public String text() {
        return delegate.text();
    }

    public LineColumn position() {
        return delegate.position();
    }

    @NotApi
    public boolean skipValue() {
        return delegate.skipValue();
    }

    @NotApi
    public @Nullable JsonTokenRange retainValue() {
        RetainedRange range = delegate.retainValue();
        return range == null ? null : JsonTokenRange.of(range);
    }

    @NotApi
    public @Nullable JsonStringSpan stringSpan() {
        return delegate.stringSpan();
    }

    static boolean isOpeningValueToken(JsonToken token) {
        return switch (token) {
            case START_OBJECT, START_ARRAY -> true;
            case STRING, NUMBER, TRUE, FALSE, NULL -> false;
            case END_OBJECT, END_ARRAY, MEMBER_NAME -> throw new IllegalStateException("token does not start a value");
        };
    }
}
