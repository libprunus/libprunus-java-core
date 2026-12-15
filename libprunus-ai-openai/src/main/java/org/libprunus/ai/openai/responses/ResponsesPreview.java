package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.string;

import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.ItemKind;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.PartKind;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.Role;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonValue;

final class ResponsesPreview {
    private enum Stage {
        NEW,
        RESPONSE,
        MESSAGE,
        TEXT,
        TEXT_DONE,
        ENDED,
        INTERRUPTED
    }

    private Stage stage = Stage.NEW;
    private long nextSequence;
    private int outputIndex;
    private int contentIndex;
    private @Nullable String item;

    void stop() {
        stage = Stage.INTERRUPTED;
    }

    boolean interrupted() {
        return stage == Stage.INTERRUPTED;
    }

    void accept(JsonObject event, long sequence, ResponsesEventType type, Consumer<String> scan) {
        if (stage == Stage.ENDED || stage == Stage.INTERRUPTED || sequence != nextSequence++) {
            stop();
            return;
        }
        switch (type) {
            case CREATED -> stage = stage == Stage.NEW ? Stage.RESPONSE : Stage.INTERRUPTED;
            case IN_PROGRESS -> {
                if (stage != Stage.RESPONSE) {
                    stop();
                }
            }
            case OUTPUT_ITEM_ADDED -> {
                var added = member(event, "item");
                item = string(added, "id");
                if (stage == Stage.RESPONSE
                        && index(event, "output_index") == outputIndex
                        && ItemKind.of(string(added, "type")) == ItemKind.MESSAGE
                        && Role.of(string(added, "role")) == Role.ASSISTANT
                        && item != null
                        && !item.isEmpty()) {
                    contentIndex = 0;
                    stage = Stage.MESSAGE;
                } else {
                    stop();
                }
            }
            case CONTENT_PART_ADDED -> {
                var part = member(event, "part");
                var text = string(part, "text");
                stage = stage == Stage.MESSAGE
                                && position(event)
                                && PartKind.of(string(part, "type")) == PartKind.OUTPUT_TEXT
                                && text != null
                                && text.isEmpty()
                        ? Stage.TEXT
                        : Stage.INTERRUPTED;
            }
            case OUTPUT_TEXT_DELTA -> {
                String delta = string(event, "delta");
                if (stage == Stage.TEXT && position(event) && delta != null) {
                    scan.accept(delta);
                } else {
                    stop();
                }
            }
            case OUTPUT_TEXT_DONE ->
                stage = stage == Stage.TEXT && position(event) ? Stage.TEXT_DONE : Stage.INTERRUPTED;
            case CONTENT_PART_DONE -> {
                if (stage == Stage.TEXT_DONE && position(event)) {
                    contentIndex++;
                    stage = Stage.MESSAGE;
                } else {
                    stop();
                }
            }
            case OUTPUT_ITEM_DONE -> {
                if (stage == Stage.MESSAGE
                        && index(event, "output_index") == outputIndex
                        && item != null
                        && item.equals(string(member(event, "item"), "id"))) {
                    outputIndex++;
                    item = null;
                    stage = Stage.RESPONSE;
                } else {
                    stop();
                }
            }
            case COMPLETED, INCOMPLETE -> stage = Stage.ENDED;
            case FAILED, ERROR, UNKNOWN -> stop();
        }
    }

    private boolean position(JsonObject event) {
        return item != null
                && item.equals(string(event, "item_id"))
                && index(event, "output_index") == outputIndex
                && index(event, "content_index") == contentIndex;
    }

    static long index(JsonValue object, String name) {
        if (!(member(object, name) instanceof JsonNumber number)) {
            return -1;
        }
        String literal = number.literal();
        long value = 0;
        for (int index = 0; index < literal.length(); index++) {
            int digit = literal.charAt(index) - '0';
            if (digit < 0 || digit > 9 || value > (Long.MAX_VALUE - digit) / 10) {
                return -1;
            }
            value = value * 10 + digit;
        }
        return value;
    }
}
