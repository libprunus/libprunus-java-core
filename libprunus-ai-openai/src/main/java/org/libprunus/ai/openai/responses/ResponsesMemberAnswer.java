package org.libprunus.ai.openai.responses;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.string;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.outcome.Answer;
import org.libprunus.ai.outcome.ExecutedAnswer;
import org.libprunus.ai.outcome.ExecutedRefusal;
import org.libprunus.ai.outcome.OutputProblem;
import org.libprunus.ai.request.AnswerFormat;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

/** Answer-only reading of a Responses body: batch members offer no tools and no search. */
final class ResponsesMemberAnswer {
    private ResponsesMemberAnswer() {}

    static ExecutedAnswer read(
            JsonObject response, ResponsesWireKinds.Status status, AnswerFormat format, JsonRecordReader reader) {
        switch (status) {
            case IN_PROGRESS -> {
                return invalid(OutputProblem.OUTPUT_INVALID);
            }
            case INCOMPLETE -> {
                return invalid(OutputProblem.INCOMPLETE);
            }
            case COMPLETED -> {}
        }
        if (!(member(response, "output") instanceof JsonArray items)) {
            return invalid(OutputProblem.OUTPUT_INVALID);
        }
        var text = new StringBuilder();
        boolean refused = false;
        for (var item : items.elements()) {
            var itemKind = ResponsesWireKinds.ItemKind.of(string(item, "type"));
            if (itemKind == ResponsesWireKinds.ItemKind.REASONING) {
                continue;
            }
            if (itemKind != ResponsesWireKinds.ItemKind.MESSAGE
                    || ResponsesWireKinds.Role.of(string(item, "role")) != ResponsesWireKinds.Role.ASSISTANT
                    || ResponsesWireKinds.Status.of(string(item, "status")) != ResponsesWireKinds.Status.COMPLETED
                    || !(member(item, "content") instanceof JsonArray content)) {
                return invalid(OutputProblem.OUTPUT_INVALID);
            }
            for (var part : content.elements()) {
                var kind = ResponsesWireKinds.PartKind.of(string(part, "type"));
                if (kind == ResponsesWireKinds.PartKind.OUTPUT_TEXT
                        && member(part, "text") instanceof JsonString partText) {
                    text.append(partText.value());
                } else if (kind == ResponsesWireKinds.PartKind.REFUSAL
                        && member(part, "refusal") instanceof JsonString) {
                    refused = true;
                } else {
                    return invalid(OutputProblem.OUTPUT_INVALID);
                }
            }
        }
        if (refused) {
            return text.isEmpty()
                    ? new ExecutedAnswer.Refusal(ExecutedRefusal.PROVIDER_REFUSAL)
                    : invalid(OutputProblem.OUTPUT_INVALID);
        }
        return answer(format, text.toString(), reader);
    }

    static ExecutedAnswer answer(AnswerFormat format, String text, JsonRecordReader reader) {
        if (text.isEmpty()) {
            return invalid(OutputProblem.OUTPUT_INVALID);
        }
        boolean valid = switch (format) {
            case AnswerFormat.Text ignored -> true;
            case AnswerFormat.JsonObject ignored -> parse(text, reader) instanceof JsonObject;
            case AnswerFormat.JsonText typed -> matches(typed.schema(), parse(text, reader));
            case AnswerFormat.JsonSchema typed -> matches(typed.schema(), parse(text, reader));
        };
        return valid ? new ExecutedAnswer.Candidate(new Answer.Text(text)) : invalid(OutputProblem.OUTPUT_INVALID);
    }

    private static boolean matches(JsonValue schema, @Nullable JsonValue value) {
        return schema instanceof JsonObject object && value != null && ResponsesSchema.accepts(object, value);
    }

    static @Nullable JsonValue parse(@Nullable String text, JsonRecordReader reader) {
        if (text == null) {
            return null;
        }
        var result = reader.read(Bytes.copyOf(text.getBytes(UTF_8)), ResponsesRecord::data);
        return result instanceof JsonRecordReader.Result.Accepted<JsonValue> accepted ? accepted.value() : null;
    }

    private static ExecutedAnswer invalid(OutputProblem problem) {
        return new ExecutedAnswer.Invalid(problem);
    }
}
