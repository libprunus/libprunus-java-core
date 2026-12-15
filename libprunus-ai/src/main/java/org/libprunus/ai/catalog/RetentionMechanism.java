package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum RetentionMechanism {
    PROMPT_CACHE("prompt_cache"),
    STORED_RESPONSE("stored_response"),
    GRAMMAR_CACHE("grammar_cache"),
    PROTECTED_BLOCK("protected_block"),
    KV("kv"),
    REMOTE_FILE("remote_file");

    private final String spelling;

    RetentionMechanism(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
