package org.libprunus.document.word.fixture

import org.libprunus.document.word.inspection.WordLimits

final class WordLimitsBuilder {
    static final long DEFAULT_TEMPLATE_BYTES = 1_000_000L
    static final long DEFAULT_EXPANDED_BYTES = 10_000_000L
    static final int DEFAULT_PACKAGE_ENTRIES = 100
    static final int DEFAULT_NESTING = 8
    static final int DEFAULT_ITEMS = 1_000
    static final int DEFAULT_VALUE_CHARACTERS = 10_000

    private WordLimitsBuilder() {}

    static WordLimits limits(Map<String, Object> overrides = [:]) {
        Map<String, Object> values = [
            maximumTemplateBytes: DEFAULT_TEMPLATE_BYTES,
            maximumExpandedBytes: DEFAULT_EXPANDED_BYTES,
            maximumPackageEntries: DEFAULT_PACKAGE_ENTRIES,
            maximumNesting: DEFAULT_NESTING,
            maximumItems: DEFAULT_ITEMS,
            maximumValueCharacters: DEFAULT_VALUE_CHARACTERS
        ] + overrides
        WordLimits.Builder builder = WordLimits.builder()
        values.each { name, value -> builder."$name"(value) }
        builder.build()
    }
}
