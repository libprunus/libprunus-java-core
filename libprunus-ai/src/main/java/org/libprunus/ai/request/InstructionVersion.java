package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.requireText;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.diagnostic.TextValidation.TextRefusals;
import org.libprunus.ai.logging.RefusalRule;

public final class InstructionVersion {

    private static final String INVALID_VERSION_LENGTH = "Instruction version length is out of range";
    private static final TextRefusals VERSION_TEXT =
            TextRefusals.withLengthAndEmptyMessage(DEFAULT::invalid, RefusalRule.RANGE, INVALID_VERSION_LENGTH);

    private final String text;

    public InstructionVersion(String text) {
        this(text, PROFILE);
    }

    public InstructionVersion(String text, ConstructionBounds bounds) {
        requireBounds(bounds);
        require(text, "instruction version", DEFAULT);
        requireText(text, bounds.instructionVersionLength(), "instruction version", VERSION_TEXT);
        this.text = text;
    }

    public String text() {
        return text;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof InstructionVersion value && text.equals(value.text);
    }

    @Override
    public int hashCode() {
        return text.hashCode();
    }

    @Override
    public String toString() {
        return "InstructionVersion[text=" + text + "]";
    }
}
