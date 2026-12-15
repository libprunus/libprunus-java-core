package org.libprunus.json;

import java.util.Objects;

public record JsonMember(String name, JsonValue value) {

    public JsonMember {
        Objects.requireNonNull(name, "name must not be null");
        Objects.requireNonNull(value, "value must not be null");
    }
}
