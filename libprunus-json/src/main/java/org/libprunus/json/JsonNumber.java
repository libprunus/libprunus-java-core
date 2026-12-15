package org.libprunus.json;

import java.util.Objects;

public record JsonNumber(String literal) implements JsonValue {

    public JsonNumber {
        Objects.requireNonNull(literal, "literal must not be null");
        if (!JsonNumberSpelling.valid(literal)) {
            throw new IllegalArgumentException("not a JSON number literal, length " + literal.length());
        }
    }
}
