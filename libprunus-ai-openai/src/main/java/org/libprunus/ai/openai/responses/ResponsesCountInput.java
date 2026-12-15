package org.libprunus.ai.openai.responses;

import java.util.ArrayList;
import java.util.List;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

sealed interface ResponsesCountInput {
    enum Shape {
        PROJECTED,
        UNCHANGED;

        ResponsesCountInput reopened() {
            return switch (this) {
                case PROJECTED -> Unavailable.UNVERIFIED;
                case UNCHANGED -> Local.BODY;
            };
        }
    }

    record Projected(JsonObject fields, ResponsesSequence.Replay replay) implements ResponsesCountInput {
        @Override
        public String toString() {
            return "Projected Responses input";
        }
    }

    enum Local implements ResponsesCountInput {
        BODY
    }

    enum Unavailable implements ResponsesCountInput {
        UNVERIFIED,
        TOO_LARGE
    }

    final class Writer {
        private static final int MAXIMUM_INPUT_ITEMS = 131_072;

        private final List<JsonMember> create = new ArrayList<>();
        private final List<JsonValue> include = new ArrayList<>();
        private final Shape shape;
        private final List<JsonMember> shared;

        Writer(Shape shape) {
            this.shape = shape;
            shared = switch (shape) {
                case PROJECTED -> new ArrayList<>();
                case UNCHANGED -> List.of();
            };
        }

        void shared(JsonMember member) {
            create.add(member);
            if (shape == Shape.PROJECTED) {
                shared.add(member);
            }
        }

        void createOnly(JsonMember member) {
            create.add(member);
        }

        void includeSources() {
            include.add(new JsonString("web_search_call.action.sources"));
        }

        void includeReasoning() {
            if (shape == Shape.PROJECTED) {
                include.add(new JsonString("reasoning.encrypted_content"));
            }
        }

        JsonObject create() {
            if (include.isEmpty()) {
                return new JsonObject(create);
            }
            var members = new ArrayList<>(create);
            members.add(new JsonMember("include", new JsonArray(include)));
            return new JsonObject(members);
        }

        ResponsesCountInput freeze(int inputItems, boolean annotated, ResponsesSequence.Replay replay) {
            if (shape == Shape.UNCHANGED) {
                return Local.BODY;
            }
            if (annotated) {
                return Unavailable.UNVERIFIED;
            }
            return inputItems > MAXIMUM_INPUT_ITEMS
                    ? Unavailable.TOO_LARGE
                    : new Projected(new JsonObject(shared), replay);
        }
    }
}
