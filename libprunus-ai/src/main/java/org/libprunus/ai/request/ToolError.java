package org.libprunus.ai.request;

import static org.libprunus.ai.construction.ConstructionBounds.MAXIMUM_TEXT_UTF16_UNITS;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.logging.RefusalRule;

/** The closed failure a tool producer reports in place of a normal output. */
public record ToolError(String message) {

    public ToolError {
        RequestText.requireWireText(message, MAXIMUM_TEXT_UTF16_UNITS);
        DEFAULT.requireCondition(
                !message.isBlank(), "tool error message", RefusalRule.NONEMPTY, "Tool error message is required");
    }

    @Override
    public String toString() {
        return "ToolError[length=" + message.length() + "]";
    }
}
