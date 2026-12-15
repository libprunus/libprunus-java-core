package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.BOUNDS_REQUIRED_MESSAGE;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.ConstructionBounds.IdentifierAlphabet;
import org.libprunus.ai.identity.region.OriginalRegion;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;

@NotApi
public abstract class IdentityText {

    @NotApi
    public enum Disclosure {
        PRINTED,
        REDACTED
    }

    @NotApi
    protected enum Grammar {
        REGISTERED,
        EXTERNAL,
        ORIGINAL_REGION
    }

    private final String text;

    protected IdentityText(String text, ConstructionBounds bounds, String subject) {
        this(text, bounds, subject, Grammar.REGISTERED);
    }

    protected IdentityText(String text, ConstructionBounds bounds, String subject, Grammar grammar) {
        BuilderLifecycle.require(bounds, "construction bounds", DEFAULT, BOUNDS_REQUIRED_MESSAGE);
        switch (grammar) {
            case REGISTERED -> requireRegistered(text, bounds, subject);
            case EXTERNAL -> bounds.requireIdentifierText(text, subject);
            case ORIGINAL_REGION -> OriginalRegion.requireValid(text, bounds.regionLength());
        }
        this.text = text;
    }

    private static void requireRegistered(String text, ConstructionBounds bounds, String subject) {
        bounds.requireIdentifierText(text, subject);
        if (bounds.identifierAlphabet() == IdentifierAlphabet.VISIBLE_ASCII) {
            for (int index = 0; index < text.length(); index++) {
                char character = text.charAt(index);
                if (character < '!' || character > '~') {
                    throw DEFAULT.invalid(
                            RefusalRule.INVALID_SYNTAX, subject, "Registered identifier must use visible ASCII");
                }
            }
        }
    }

    protected abstract Disclosure disclosure();

    protected final String value() {
        return text;
    }

    @Override
    public final boolean equals(@Nullable Object other) {
        return other instanceof IdentityText value && getClass() == value.getClass() && text.equals(value.text);
    }

    @Override
    public final int hashCode() {
        return text.hashCode();
    }

    @Override
    public final String toString() {
        String name = getClass().getSimpleName();
        return switch (disclosure()) {
            case PRINTED -> name + "[text=" + text + "]";
            case REDACTED -> name;
        };
    }
}
