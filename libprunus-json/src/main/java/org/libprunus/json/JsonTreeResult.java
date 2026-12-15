package org.libprunus.json;

import org.libprunus.json.JsonRefusal.Rule;

public sealed interface JsonTreeResult permits JsonTreeResult.Accepted, JsonTreeResult.Rejected {

    record Accepted(JsonIJsonProof proof) implements JsonTreeResult {}

    record Rejected(Kind kind, JsonTreePosition position) implements JsonTreeResult {}

    enum Kind {
        UNPAIRED_SURROGATE(Rule.UNPAIRED_SURROGATE),
        NONCHARACTER(Rule.NONCHARACTER),
        DUPLICATE_MEMBER(Rule.DUPLICATE_MEMBER),
        TEXT_LENGTH(Rule.TEXT_LENGTH),
        NESTING_DEPTH(Rule.NESTING_DEPTH),
        NUMBER_OUT_OF_RANGE(Rule.NUMBER_OUT_OF_RANGE);

        private final Rule rule;

        Kind(Rule rule) {
            this.rule = rule;
        }

        Rule rule() {
            return rule;
        }
    }
}
