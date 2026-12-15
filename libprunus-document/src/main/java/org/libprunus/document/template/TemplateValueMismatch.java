package org.libprunus.document.template;

import org.libprunus.core.annotation.NotApi;

public enum TemplateValueMismatch {
    MISSING_VALUE,
    UNDECLARED_VALUE,
    WRONG_KIND,
    STRUCTURAL_LIMIT,
    DUPLICATE_MEMBER,
    NULL_VALUE,
    INVALID_INTENT,
    VALUE_TOO_LONG,
    INVALID_POSITION_FACT;

    @NotApi
    public int priority() {
        return switch (this) {
            case STRUCTURAL_LIMIT -> 0;
            case DUPLICATE_MEMBER -> 1;
            case INVALID_POSITION_FACT -> 2;
            case MISSING_VALUE -> 3;
            case UNDECLARED_VALUE -> 4;
            case WRONG_KIND, NULL_VALUE, INVALID_INTENT -> 5;
            case VALUE_TOO_LONG -> 6;
        };
    }
}
