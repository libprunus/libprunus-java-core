package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.MAXIMUM_TEXT_UTF16_UNITS;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.json.JsonValue;

public record NamedValue(String name, JsonValue value) {
    public NamedValue {
        RequestText.requireWireText(name, MAXIMUM_TEXT_UTF16_UNITS);
        require(value, "binding value", DEFAULT);
    }

    @Override
    public String toString() {
        return "NamedValue";
    }
}
