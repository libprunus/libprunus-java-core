package org.libprunus.document.rendering;

import java.util.Objects;

public record RenderingBudgets(
        int templateCharacters,
        int markers,
        int valueCharacters,
        long totalValueCharacters,
        long expansionUnits,
        MarkdownLimits markdown) {
    private static final int DEFAULT_VALUE_CHARACTERS = 65_536;
    private static final long DEFAULT_TOTAL_VALUE_CHARACTERS = 1_048_576L;
    private static final long DEFAULT_EXPANSION_UNITS = 262_144L;

    public static final RenderingBudgets DEFAULT = new RenderingBudgets(
            256 * 1024,
            32_768,
            DEFAULT_VALUE_CHARACTERS,
            DEFAULT_TOTAL_VALUE_CHARACTERS,
            DEFAULT_EXPANSION_UNITS,
            MarkdownLimits.builder().build());

    public RenderingBudgets {
        Objects.requireNonNull(markdown);
        if (templateCharacters < 0
                || markers < 0
                || valueCharacters < 0
                || totalValueCharacters < 0
                || expansionUnits < 0) {
            throw new IllegalArgumentException("Negative rendering budget");
        }
    }
}
