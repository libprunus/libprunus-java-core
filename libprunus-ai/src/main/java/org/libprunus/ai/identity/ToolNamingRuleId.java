package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class ToolNamingRuleId extends IdentityText {

    public ToolNamingRuleId(String text) {
        this(text, PROFILE);
    }

    public ToolNamingRuleId(String text, ConstructionBounds bounds) {
        super(text, bounds, "tool naming rule id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
