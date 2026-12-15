package org.libprunus.json;

public sealed interface JsonReadResult permits JsonReadResult.Accepted, JsonReadResult.Rejected {

    record Accepted() implements JsonReadResult {}

    record Rejected(JsonFailure kind, LineColumn position) implements JsonReadResult {}
}
