package org.libprunus.core.plugin.aot.task;

import org.jspecify.annotations.Nullable;

final class BindingClassName {

    private BindingClassName() {
        throw new UnsupportedOperationException();
    }

    public static @Nullable String stripOrNull(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.strip();
    }
}
