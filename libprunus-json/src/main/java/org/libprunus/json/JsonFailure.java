package org.libprunus.json;

import org.libprunus.json.JsonRefusal.Rule;

public enum JsonFailure {
    JSON_SYNTAX(Rule.JSON_SYNTAX),
    INVALID_UTF8(Rule.INVALID_UTF8),
    UNPAIRED_SURROGATE(Rule.UNPAIRED_SURROGATE),
    NONCHARACTER(Rule.NONCHARACTER),
    DUPLICATE_MEMBER(Rule.DUPLICATE_MEMBER),
    TEXT_LENGTH(Rule.TEXT_LENGTH),
    NESTING_DEPTH(Rule.NESTING_DEPTH);

    private final Rule rule;

    JsonFailure(Rule rule) {
        this.rule = rule;
    }

    Rule rule() {
        return rule;
    }
}
