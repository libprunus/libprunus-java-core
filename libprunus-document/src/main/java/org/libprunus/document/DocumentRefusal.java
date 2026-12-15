package org.libprunus.document;

import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@NullMarked
public enum DocumentRefusal {
    VALUE_CHARACTERS,
    OUTPUT_BYTES,
    WORD_XML_DEPTH,
    POSITION,
    PLAN_UNITS,
    MARKDOWN_SOURCE_CHARACTERS,
    INVALID_UNICODE;

    private static final Logger LOGGER = LoggerFactory.getLogger(DocumentRefusal.class);

    public void log(Stage stage) {
        LOGGER.debug("Document refused: rule={} stage={}", name(), stage.name());
    }

    public static void refuse(Enum<?> rule, Stage stage) {
        LOGGER.debug("Document refused: rule={} stage={}", rule.name(), stage.name());
    }

    public static void logArchive(String rule, ArchiveStage stage) {
        LOGGER.debug("ZIP refused: rule={} stage={}", rule, stage);
    }

    public enum ArchiveStage {
        CONFIGURE,
        NAMING,
        PREFLIGHT,
        WRITING
    }

    public enum Stage {
        SOURCE_ADMISSION,
        DEPTH_PREFLIGHT,
        TABLE_PREFLIGHT,
        COMMONMARK_PARSE,
        SYNTAX_TREE,
        WORD_MARKDOWN_VALUE,
        TEXT_OUTPUT,
        CONFIGURE,
        LOCATE,
        PLAN,
        PLAN_BLOCKS,
        VALUE_MAPPING,
        TEXT_DECODING,
        TEXT_EXTRACTION
    }
}
