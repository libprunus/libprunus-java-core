package org.libprunus.document.template.fixture

import org.libprunus.document.template.TextLimits

final class TextLimitsBuilder {
    static final int DEFAULT_OUTPUT_BYTES = 1_000_000

    private TextLimitsBuilder() {}

    static TextLimits limits(int maximumOutputBytes = DEFAULT_OUTPUT_BYTES) {
        TextLimits.builder().maximumOutputBytes(maximumOutputBytes).build()
    }
}
