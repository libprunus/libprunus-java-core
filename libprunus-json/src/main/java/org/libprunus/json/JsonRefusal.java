package org.libprunus.json;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class JsonRefusal {

    enum Rule {
        JSON_SYNTAX,
        INVALID_UTF8,
        UNPAIRED_SURROGATE,
        NONCHARACTER,
        DUPLICATE_MEMBER,
        TEXT_LENGTH,
        NESTING_DEPTH,
        NUMBER_OUT_OF_RANGE,
        BYTE_LIMIT,
        WRITER_FINISHED,
        TOKEN_TEXT,
        RETENTION_STATE,
        TOKEN_COUNT,
        UTF16_LENGTH
    }

    enum Operation {
        LIMITS("limits"),
        READ("read"),
        TREE_CHECK("treeCheck"),
        WRITE("write"),
        RETAIN_VALUE("retainValue");

        private final String label;

        Operation(String label) {
            this.label = label;
        }
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(JsonRefusal.class);

    private JsonRefusal() {}

    static void log(Rule rule, Operation operation) {
        LOGGER.debug("JSON refused: rule={} operation={}", rule.name(), operation.label);
    }
}
