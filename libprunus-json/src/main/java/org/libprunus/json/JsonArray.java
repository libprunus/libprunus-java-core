package org.libprunus.json;

import java.util.List;

public final class JsonArray extends JsonContainer implements JsonValue {

    private final List<JsonValue> elements;

    public JsonArray(List<JsonValue> elements) {
        this.elements = List.copyOf(elements);
    }

    public List<JsonValue> elements() {
        return elements;
    }

    @Override
    public boolean equals(Object other) {
        return this == other
                || other instanceof JsonArray that
                        && hashCode() == that.hashCode()
                        && sameContents(elements, that.elements);
    }

    @Override
    public int hashCode() {
        return cachedHash(elements);
    }
}
