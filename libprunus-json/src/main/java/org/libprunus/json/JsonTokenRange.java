package org.libprunus.json;

import org.libprunus.core.annotation.NotApi;

@NotApi
public final class JsonTokenRange {

    private final RetainedRange range;

    private JsonTokenRange(RetainedRange range) {
        this.range = range;
    }

    static JsonTokenRange of(RetainedRange range) {
        return new JsonTokenRange(range);
    }

    public JsonCursor cursor() {
        return JsonCursor.retained(new RetainedCursor(range));
    }
}
