package org.libprunus.ai.openai.responses;

import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

enum ResponsesEventType {
    CREATED("response.created"),
    IN_PROGRESS("response.in_progress"),
    COMPLETED("response.completed"),
    INCOMPLETE("response.incomplete"),
    FAILED("response.failed"),
    ERROR("error"),
    OUTPUT_ITEM_ADDED("response.output_item.added"),
    OUTPUT_ITEM_DONE("response.output_item.done"),
    CONTENT_PART_ADDED("response.content_part.added"),
    CONTENT_PART_DONE("response.content_part.done"),
    OUTPUT_TEXT_DELTA("response.output_text.delta"),
    OUTPUT_TEXT_DONE("response.output_text.done"),
    UNKNOWN(null);

    private static final Map<String, ResponsesEventType> BY_SPELLING = index();

    private final @Nullable String spelling;

    ResponsesEventType(@Nullable String spelling) {
        this.spelling = spelling;
    }

    static ResponsesEventType of(String spelling) {
        return BY_SPELLING.getOrDefault(spelling, UNKNOWN);
    }

    private static Map<String, ResponsesEventType> index() {
        var byName = new HashMap<String, ResponsesEventType>();
        for (var type : values()) {
            if (type.spelling != null) {
                byName.put(type.spelling, type);
            }
        }
        return Map.copyOf(byName);
    }
}
