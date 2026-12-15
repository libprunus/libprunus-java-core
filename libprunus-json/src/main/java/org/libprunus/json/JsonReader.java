package org.libprunus.json;

import org.libprunus.core.bytes.Bytes;

public final class JsonReader {

    private final OnlineTokens tokens;
    private final JsonCursor cursor;

    private JsonReader(OnlineTokens tokens) {
        this.tokens = tokens;
        cursor = JsonCursor.online(tokens);
    }

    public static JsonReader open(Bytes utf8, JsonLimits limits) {
        return fromChunks(new BytesChunkSource(utf8), utf8, limits);
    }

    static JsonReader fromChunks(Utf8ChunkSource source, Bytes input, JsonLimits limits) {
        return new JsonReader(new OnlineTokens(source, input, limits));
    }

    public static JsonReader draft(Bytes utf8, JsonLimits limits) {
        return new JsonReader(
                new OnlineTokens(new BytesChunkSource(utf8), utf8, limits, OnlineTokens.Duplicates.AFTER_SYNTAX));
    }

    public void stop() {
        tokens.stop();
    }

    public JsonCursor cursor() {
        return cursor;
    }

    public JsonReadResult finish() {
        return tokens.finish();
    }
}
