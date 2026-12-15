package org.libprunus.document.text.output.fixture

import org.libprunus.document.text.output.TextLimits

final class TextLimitsFixtures {
    static final int DEFAULT_OUTPUT_BYTES = 1_000_000

    private TextLimitsFixtures() {}

    static TextLimits limits(int maximumOutputBytes = DEFAULT_OUTPUT_BYTES) {
        TextLimits.builder().maximumOutputBytes(maximumOutputBytes).build()
    }
}
