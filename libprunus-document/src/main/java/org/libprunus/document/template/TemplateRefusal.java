package org.libprunus.document.template;

public enum TemplateRefusal {
    EMPTY_NAME,
    NAME_TOO_LONG,
    INVALID_NAME_CHARACTER,
    UNCLOSED_MARKER,
    UNCLOSED_PART,
    UNEXPECTED_PART_END,
    MISMATCHED_PART_END,
    NESTED_PART,
    CONFLICTING_FIELD
}
