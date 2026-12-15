package org.libprunus.ai.openai.responses.fixture;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.client.fixture.PeerReply;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonToken;
import org.libprunus.json.JsonValue;
import org.libprunus.json.JsonWriteResult;
import org.libprunus.json.JsonWriter;

public final class ResponsesPeerReplies {
    public static final String ANSWER_TEXT = "Shipment summary for the quarter is ready.";

    private ResponsesPeerReplies() {}

    public static JsonObject envelope(JsonObject changes) {
        var merged = new LinkedHashMap<String, JsonValue>();
        for (var member : defaultEnvelope().members()) {
            merged.put(member.name(), member.value());
        }
        for (var member : changes.members()) {
            merged.put(member.name(), member.value());
        }
        var members = new ArrayList<JsonMember>();
        merged.forEach((name, value) -> members.add(new JsonMember(name, value)));
        return new JsonObject(members);
    }

    public static String frame(int sequence, String type, JsonObject fields, FrameStyle style) {
        var members = new ArrayList<JsonMember>();
        members.add(new JsonMember("sequence_number", new JsonNumber(Integer.toString(sequence))));
        members.add(new JsonMember("type", new JsonString(type)));
        members.addAll(fields.members());
        var lineEnding = style.lineEnding().text();
        return style.leadingComment().lines(lineEnding)
                + style.eventLabel().line(type, lineEnding)
                + "data: "
                + style.payloadLayout().lay(members, lineEnding)
                + lineEnding
                + lineEnding;
    }

    public static PeerReply completed(Delivery delivery, JsonObject response) {
        return switch (delivery) {
            case SINGLE -> PeerReply.json(text(response));
            case STREAM -> {
                var created = inProgress(response, new JsonString("in_progress"), new JsonArray(List.of()));
                yield PeerReply.events(frame(0, "response.created", wrapped(created), FrameStyle.PLAIN)
                        + frame(1, "response.completed", wrapped(response), FrameStyle.PLAIN));
            }
            case BATCH -> throw new IllegalArgumentException("A completed reply has no batch delivery");
        };
    }

    public static PeerReply inputTokens(long count) {
        return PeerReply.json(text(new JsonObject(List.of(
                new JsonMember("object", new JsonString("response.input_tokens")),
                new JsonMember("input_tokens", new JsonNumber(Long.toString(count)))))));
    }

    public static ErrorReplyBuilder error() {
        return new ErrorReplyBuilder();
    }

    public static JsonObject outputText(String text) {
        return new JsonObject(List.of(
                new JsonMember("type", new JsonString("output_text")),
                new JsonMember("text", new JsonString(text)),
                new JsonMember("annotations", new JsonArray(List.of())),
                new JsonMember("logprobs", new JsonArray(List.of()))));
    }

    public static JsonObject outputMessage(String id, String text) {
        return new JsonObject(List.of(
                new JsonMember("id", new JsonString(id)),
                new JsonMember("type", new JsonString("message")),
                new JsonMember("role", new JsonString("assistant")),
                new JsonMember("status", new JsonString("completed")),
                new JsonMember("content", new JsonArray(List.of(outputText(text))))));
    }

    private static JsonObject defaultEnvelope() {
        var message = outputMessage("item", ANSWER_TEXT);
        return new JsonObject(List.of(
                new JsonMember("object", new JsonString("response")),
                new JsonMember("id", new JsonString("reply")),
                new JsonMember("access_programs", JsonNull.NULL),
                new JsonMember("created_at", new JsonNumber("1741476777")),
                new JsonMember("status", new JsonString("completed")),
                new JsonMember("error", JsonNull.NULL),
                new JsonMember("incomplete_details", JsonNull.NULL),
                new JsonMember("instructions", JsonNull.NULL),
                new JsonMember("model", new JsonString(ResponsesRegistration.REMOTE_MODEL)),
                new JsonMember("tools", new JsonArray(List.of())),
                new JsonMember("output", new JsonArray(List.of(message))),
                new JsonMember("parallel_tool_calls", JsonBoolean.TRUE),
                new JsonMember("metadata", new JsonObject(List.of())),
                new JsonMember("tool_choice", new JsonString("auto")),
                new JsonMember("temperature", new JsonNumber("1")),
                new JsonMember("top_p", new JsonNumber("1"))));
    }

    private static JsonObject inProgress(JsonObject response, JsonValue status, JsonValue output) {
        return replaced(replaced(response, "status", status), "output", output);
    }

    private static JsonObject replaced(JsonObject object, String name, JsonValue value) {
        var members = new ArrayList<JsonMember>();
        var found = false;
        for (var member : object.members()) {
            if (member.name().equals(name)) {
                members.add(new JsonMember(name, value));
                found = true;
            } else {
                members.add(member);
            }
        }
        if (!found) {
            members.add(new JsonMember(name, value));
        }
        return new JsonObject(members);
    }

    private static JsonObject wrapped(JsonObject response) {
        return new JsonObject(List.of(new JsonMember("response", response)));
    }

    public static String text(JsonValue value) {
        var writer = JsonWriter.ordinary(JsonOutput.bytes());
        emit(writer, value);
        if (writer.finish() instanceof JsonWriteResult.Written written) {
            return new String(written.utf8().toArray(), StandardCharsets.UTF_8);
        }
        throw new IllegalStateException("The fixture JSON could not be written");
    }

    private static void emit(JsonWriter writer, JsonValue value) {
        switch (value) {
            case JsonObject object -> {
                emitToken(writer, JsonToken.START_OBJECT);
                for (var member : object.members()) {
                    writer.emit(JsonToken.MEMBER_NAME, member.name());
                    emit(writer, member.value());
                }
                emitToken(writer, JsonToken.END_OBJECT);
            }
            case JsonArray array -> {
                emitToken(writer, JsonToken.START_ARRAY);
                array.elements().forEach(element -> emit(writer, element));
                emitToken(writer, JsonToken.END_ARRAY);
            }
            case JsonString string -> writer.emit(JsonToken.STRING, string.value());
            case JsonNumber number -> writer.emit(JsonToken.NUMBER, number.literal());
            case JsonBoolean bool -> emitToken(writer, bool == JsonBoolean.TRUE ? JsonToken.TRUE : JsonToken.FALSE);
            case JsonNull ignored -> emitToken(writer, JsonToken.NULL);
        }
    }

    private static void emitToken(JsonWriter writer, JsonToken token) {
        writer.emit(token, null);
    }

    public enum FrameStyle {
        PLAIN(LineEnding.LF, PayloadLayout.SINGLE_LINE, LeadingComment.NONE, EventLabel.NAMED),
        CRLF(LineEnding.CRLF, PayloadLayout.SINGLE_LINE, LeadingComment.NONE, EventLabel.NAMED),
        CR(LineEnding.CR, PayloadLayout.SINGLE_LINE, LeadingComment.NONE, EventLabel.NAMED),
        MULTI_DATA_LINES(LineEnding.LF, PayloadLayout.MULTI_LINE, LeadingComment.NONE, EventLabel.NAMED),
        HEARTBEAT_FIRST(LineEnding.LF, PayloadLayout.SINGLE_LINE, LeadingComment.KEEP_ALIVE, EventLabel.NAMED),
        UNNAMED_EVENTS(LineEnding.LF, PayloadLayout.SINGLE_LINE, LeadingComment.NONE, EventLabel.UNNAMED);

        private final LineEnding lineEnding;
        private final PayloadLayout payloadLayout;
        private final LeadingComment leadingComment;
        private final EventLabel eventLabel;

        FrameStyle(
                LineEnding lineEnding,
                PayloadLayout payloadLayout,
                LeadingComment leadingComment,
                EventLabel eventLabel) {
            this.lineEnding = lineEnding;
            this.payloadLayout = payloadLayout;
            this.leadingComment = leadingComment;
            this.eventLabel = eventLabel;
        }

        LineEnding lineEnding() {
            return lineEnding;
        }

        PayloadLayout payloadLayout() {
            return payloadLayout;
        }

        LeadingComment leadingComment() {
            return leadingComment;
        }

        EventLabel eventLabel() {
            return eventLabel;
        }
    }

    enum LineEnding {
        LF("\n"),
        CRLF("\r\n"),
        CR("\r");

        private final String text;

        LineEnding(String text) {
            this.text = text;
        }

        String text() {
            return text;
        }
    }

    enum PayloadLayout {
        SINGLE_LINE {
            @Override
            String lay(List<JsonMember> members, String lineEnding) {
                return text(new JsonObject(members));
            }
        },
        MULTI_LINE {
            @Override
            String lay(List<JsonMember> members, String lineEnding) {
                var head = text(new JsonObject(members.subList(0, 1)));
                var tail = text(new JsonObject(members.subList(1, members.size())));
                return head.substring(0, head.length() - 1) + "," + lineEnding + "data: " + tail.substring(1);
            }
        };

        abstract String lay(List<JsonMember> members, String lineEnding);
    }

    enum LeadingComment {
        NONE {
            @Override
            String lines(String lineEnding) {
                return "";
            }
        },
        KEEP_ALIVE {
            @Override
            String lines(String lineEnding) {
                return ": keep-alive" + lineEnding + lineEnding;
            }
        };

        abstract String lines(String lineEnding);
    }

    enum EventLabel {
        NAMED {
            @Override
            String line(String type, String lineEnding) {
                return "event: " + type + lineEnding;
            }
        },
        UNNAMED {
            @Override
            String line(String type, String lineEnding) {
                return "";
            }
        };

        abstract String line(String type, String lineEnding);
    }

    public static final class ErrorReplyBuilder {
        private @Nullable String type;
        private JsonValue code = JsonNull.NULL;
        private @Nullable String message;

        ErrorReplyBuilder() {}

        public ErrorReplyBuilder type(String type) {
            this.type = type;
            return this;
        }

        public ErrorReplyBuilder code(String code) {
            this.code = new JsonString(code);
            return this;
        }

        public ErrorReplyBuilder message(String message) {
            this.message = message;
            return this;
        }

        public String build() {
            if (message == null) {
                throw new IllegalStateException("An error body needs a message");
            }
            var members = new ArrayList<JsonMember>();
            members.add(new JsonMember("message", new JsonString(message)));
            if (type != null) {
                members.add(new JsonMember("type", new JsonString(type)));
            }
            members.add(new JsonMember("param", JsonNull.NULL));
            members.add(new JsonMember("code", code));
            return text(new JsonObject(List.of(new JsonMember("error", new JsonObject(members)))));
        }
    }
}
