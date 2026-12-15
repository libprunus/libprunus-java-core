package org.libprunus.ai.openai.responses;

import org.libprunus.core.annotation.NotApi;

@NotApi
public final class ResponsesWire {
    public static final String PATH = "/v1/responses";
    public static final String COUNT_PATH = PATH + "/input_tokens";

    private ResponsesWire() {}
}
