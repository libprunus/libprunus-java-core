package org.libprunus.json;

import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonRefusal.Rule;

public sealed interface JsonWriteResult
        permits JsonWriteResult.Written, JsonWriteResult.Digested, JsonWriteResult.Rejected {

    record Written(Bytes utf8) implements JsonWriteResult {}

    record Digested() implements JsonWriteResult {}

    record Rejected(Kind kind) implements JsonWriteResult {}

    enum Kind {
        TEXT_LENGTH(Rule.TEXT_LENGTH),
        NUMBER_OUT_OF_RANGE(Rule.NUMBER_OUT_OF_RANGE),
        BYTE_LIMIT(Rule.BYTE_LIMIT);

        private final Rule rule;

        Kind(Rule rule) {
            this.rule = rule;
        }

        Rule rule() {
            return rule;
        }
    }
}
