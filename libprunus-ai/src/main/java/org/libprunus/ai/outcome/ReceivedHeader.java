package org.libprunus.ai.outcome;

import org.jspecify.annotations.Nullable;

public final class ReceivedHeader {

    private final String name;
    private final String value;

    private ReceivedHeader(String name, String value) {
        this.name = name;
        this.value = value;
    }

    static ReceivedHeader parsed(String name, String value) {
        return new ReceivedHeader(name, value);
    }

    public String name() {
        return name;
    }

    public String value() {
        return value;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ReceivedHeader field && name.equals(field.name) && value.equals(field.value);
    }

    @Override
    public int hashCode() {
        return 31 * name.hashCode() + value.hashCode();
    }
}
