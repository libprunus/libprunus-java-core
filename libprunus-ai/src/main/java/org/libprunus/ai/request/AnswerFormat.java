package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.schema.Strictness;
import org.libprunus.json.JsonValue;

public sealed interface AnswerFormat
        permits AnswerFormat.Text, AnswerFormat.JsonObject, AnswerFormat.JsonText, AnswerFormat.JsonSchema {
    record Text() implements AnswerFormat {}

    record JsonObject() implements AnswerFormat {}

    record JsonText(JsonValue schema) implements AnswerFormat {

        public JsonText {
            require(schema, "answer schema", DEFAULT);
        }
    }

    record JsonSchema(JsonValue schema, Strictness strictness) implements AnswerFormat {

        public JsonSchema {
            require(schema, "answer schema", DEFAULT);
            require(strictness, "answer schema strictness", DEFAULT);
        }
    }
}
