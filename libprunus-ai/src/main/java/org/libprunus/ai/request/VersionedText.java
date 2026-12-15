package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.MAXIMUM_TEXT_UTF16_UNITS;
import static org.libprunus.ai.construction.Validation.DEFAULT;

public record VersionedText(InstructionVersion version, String text) {
    public VersionedText {
        require(version, "instruction version", DEFAULT);
        RequestText.requireWireText(text, MAXIMUM_TEXT_UTF16_UNITS);
    }

    @Override
    public String toString() {
        return "VersionedText[length=" + text.length() + "]";
    }
}
