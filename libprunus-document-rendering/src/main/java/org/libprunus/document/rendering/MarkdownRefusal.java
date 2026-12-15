package org.libprunus.document.rendering;

import org.libprunus.core.annotation.NotApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@NotApi
public enum MarkdownRefusal {
    SOURCE_LIMIT,
    TABLE_LIMIT,
    NESTING_LIMIT,
    NODE_LIMIT,
    CANCELLED,
    TOTAL_CHARACTERS,
    RETAINED_SOURCE_CHARACTERS,
    MEMBER_SOURCE_CHARACTERS,
    MEMBER_TABLE_CELLS,
    PARSER_TABLE_CELLS,
    PARSER_NESTING,
    LIST_DEPTH,
    RETAINED_ALLOWANCE,
    SCALAR_MARKDOWN;

    private static final Logger LOGGER = LoggerFactory.getLogger(MarkdownRefusal.class);

    @NotApi
    public void log(Enum<?> stage) {
        LOGGER.debug("Markdown refused: rule={} stage={}", name(), stage.name());
    }

    void checkNonnegative(long limit) {
        if (limit < 0) {
            log(Stage.CONFIGURE);
            throw new IllegalArgumentException(name() + " must be nonnegative");
        }
    }

    enum Stage {
        CONFIGURE,
        RESOLVE
    }
}
