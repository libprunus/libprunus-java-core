package org.libprunus.ai.openai.responses;

import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.json.JsonCursor;
import org.libprunus.json.JsonValue;

final class ResponsesRecord {
    private ResponsesRecord() {}

    static JsonValue envelope(JsonCursor cursor) {
        return JsonRecordReader.tree(cursor);
    }

    static JsonValue data(JsonCursor cursor) {
        return JsonRecordReader.tree(cursor);
    }
}
