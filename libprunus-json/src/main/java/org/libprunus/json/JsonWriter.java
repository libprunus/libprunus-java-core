package org.libprunus.json;

import org.jspecify.annotations.Nullable;

public final class JsonWriter {

    private final JsonEmitter emitter;

    private JsonWriter(JsonEmitter emitter) {
        this.emitter = emitter;
    }

    public static JsonWriteResult canonical(JsonValue root, long maxWrittenCodePoints, JsonOutput output) {
        JsonEmitter emitter = JsonEmitter.canonical(maxWrittenCodePoints, output);
        TreeTraversal.emit(root, emitter);
        return emitter.finish();
    }

    public static JsonWriteResult canonical(JsonValue root, JsonOutput output) {
        return canonical(root, JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS, output);
    }

    public static JsonWriteResult exact(JsonValue root, long maxWrittenCodePoints, JsonOutput output) {
        JsonEmitter emitter = new JsonEmitter(maxWrittenCodePoints, output);
        TreeTraversal.emit(root, emitter);
        return emitter.finish();
    }

    public static JsonWriter ordinary(long maxWrittenCodePoints, JsonOutput output) {
        return new JsonWriter(new JsonEmitter(maxWrittenCodePoints, output));
    }

    public static JsonWriter ordinary(JsonOutput output) {
        return ordinary(JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS, output);
    }

    public boolean emit(JsonToken token, @Nullable String text) {
        return emitter.emit(token, text);
    }

    public JsonWriteResult finish() {
        return emitter.finish();
    }
}
