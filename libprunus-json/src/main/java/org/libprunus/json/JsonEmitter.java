package org.libprunus.json;

import java.util.ArrayDeque;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.libprunus.json.JsonRefusal.Operation;
import org.libprunus.json.JsonRefusal.Rule;

final class JsonEmitter {

    private sealed interface Stage permits Open, RefusedEmission, Finished {}

    private enum Open implements Stage {
        INSTANCE
    }

    private record RefusedEmission(JsonWriteResult.Kind kind) implements Stage {}

    private record Finished(JsonWriteResult result) implements Stage {}

    private enum Mode {
        ORDINARY,
        CANONICAL
    }

    private enum Context {
        EMPTY_ROOT,
        COMPLETE_ROOT,
        FIRST_ARRAY_VALUE,
        NEXT_ARRAY_VALUE,
        FIRST_OBJECT_NAME,
        NEXT_OBJECT_NAME,
        OBJECT_VALUE
    }

    private final Mode mode;
    private final WrittenBudget budget;
    private final JsonOutput output;
    private final Utf8Emission encoding;
    private final QuotedText quoted = new QuotedText();
    private final ArrayDeque<Context> contexts = new ArrayDeque<>();
    private Stage stage = Open.INSTANCE;

    JsonEmitter(long maxWrittenCodePoints, JsonOutput output) {
        this(maxWrittenCodePoints, output, Mode.ORDINARY);
    }

    private JsonEmitter(long maxWrittenCodePoints, JsonOutput output, Mode mode) {
        JsonLimits.requireWrittenCodePointLimit(maxWrittenCodePoints, Operation.WRITE);
        budget = new WrittenBudget(maxWrittenCodePoints);
        this.output = Objects.requireNonNull(output);
        this.mode = mode;
        encoding = new Utf8Emission(output);
        contexts.push(Context.EMPTY_ROOT);
    }

    static JsonEmitter canonical(long maxWrittenCodePoints, JsonOutput output) {
        return new JsonEmitter(maxWrittenCodePoints, output, Mode.CANONICAL);
    }

    boolean emit(JsonToken token, @Nullable String text) {
        if (stage instanceof Finished) {
            JsonRefusal.log(Rule.WRITER_FINISHED, Operation.WRITE);
            throw new IllegalStateException("writer is finished");
        }
        if (token.requiresText() != (text != null)) {
            JsonRefusal.log(Rule.TOKEN_TEXT, Operation.WRITE);
            throw new IllegalArgumentException("token and text do not match");
        }
        return switch (token) {
            case MEMBER_NAME -> member(Objects.requireNonNull(text));
            case END_OBJECT, END_ARRAY -> close(token);
            case NUMBER -> number(Objects.requireNonNull(text));
            case STRING -> string(Objects.requireNonNull(text));
            case START_OBJECT, START_ARRAY -> open(token);
            case TRUE, FALSE, NULL -> asciiValue(JsonSpelling.forToken(token));
        };
    }

    boolean checkFirstMemberQuoteBudget() {
        int width = JsonSpelling.QUOTE.width();
        if (!budget.permits(width)) {
            return reject(JsonWriteResult.Kind.TEXT_LENGTH);
        }
        return output.permitsBytes(width) || reject(JsonWriteResult.Kind.BYTE_LIMIT);
    }

    JsonWriteResult finish() {
        if (stage instanceof Finished finished) {
            return finished.result();
        }
        JsonWriteResult result = switch (stage) {
            case Open ignored -> completeOutput();
            case RefusedEmission refused -> new JsonWriteResult.Rejected(refused.kind());
            case Finished finished -> finished.result();
        };
        stage = new Finished(result);
        return result;
    }

    private JsonWriteResult completeOutput() {
        if (contexts.element() != Context.COMPLETE_ROOT) {
            JsonRefusal.log(Rule.JSON_SYNTAX, Operation.WRITE);
            throw new IllegalStateException("document is incomplete");
        }
        return output.complete();
    }

    private boolean member(String name) {
        if (mode == Mode.ORDINARY) {
            QuotedText.requireIJson(name);
        }
        JsonSpelling separator = switch (contexts.element()) {
            case FIRST_OBJECT_NAME -> JsonSpelling.NO_SEPARATOR;
            case NEXT_OBJECT_NAME -> JsonSpelling.COMMA;
            case EMPTY_ROOT, COMPLETE_ROOT, FIRST_ARRAY_VALUE, NEXT_ARRAY_VALUE, OBJECT_VALUE ->
                throw invalidSequence("member name is out of sequence");
        };
        replaceContext(Context.OBJECT_VALUE);
        return writeQuoted(separator, name);
    }

    private boolean string(String text) {
        if (mode == Mode.ORDINARY) {
            QuotedText.requireIJson(text);
        }
        return writeQuoted(consumeValue(), text);
    }

    private boolean number(String literal) {
        if (mode == Mode.ORDINARY && !JsonNumberSpelling.valid(literal)) {
            JsonRefusal.log(Rule.JSON_SYNTAX, Operation.WRITE);
            throw new IllegalArgumentException("invalid JSON number literal");
        }
        JsonSpelling separator = consumeValue();
        if (stage != Open.INSTANCE) {
            return false;
        }
        String spelling = mode == Mode.ORDINARY ? literal : CanonicalNumber.render(literal);
        if (spelling == null) {
            return reject(JsonWriteResult.Kind.NUMBER_OUT_OF_RANGE);
        }
        return writeSeparator(separator) && writeAscii(spelling);
    }

    private boolean open(JsonToken token) {
        boolean written = asciiValue(JsonSpelling.forToken(token));
        contexts.push(token == JsonToken.START_OBJECT ? Context.FIRST_OBJECT_NAME : Context.FIRST_ARRAY_VALUE);
        return written;
    }

    private boolean close(JsonToken token) {
        boolean object = token == JsonToken.END_OBJECT;
        boolean matches = switch (contexts.element()) {
            case FIRST_OBJECT_NAME, NEXT_OBJECT_NAME -> object;
            case FIRST_ARRAY_VALUE, NEXT_ARRAY_VALUE -> !object;
            case EMPTY_ROOT, COMPLETE_ROOT, OBJECT_VALUE -> false;
        };
        if (!matches) {
            throw invalidSequence("container closer is out of sequence");
        }
        contexts.pop();
        return writeAscii(JsonSpelling.forToken(token).text());
    }

    private JsonSpelling consumeValue() {
        return switch (contexts.element()) {
            case EMPTY_ROOT -> {
                replaceContext(Context.COMPLETE_ROOT);
                yield JsonSpelling.NO_SEPARATOR;
            }
            case FIRST_ARRAY_VALUE -> {
                replaceContext(Context.NEXT_ARRAY_VALUE);
                yield JsonSpelling.NO_SEPARATOR;
            }
            case NEXT_ARRAY_VALUE -> JsonSpelling.COMMA;
            case OBJECT_VALUE -> {
                replaceContext(Context.NEXT_OBJECT_NAME);
                yield JsonSpelling.COLON;
            }
            case COMPLETE_ROOT -> throw invalidSequence("document already has a root value");
            case FIRST_OBJECT_NAME, NEXT_OBJECT_NAME -> throw invalidSequence("member name is required");
        };
    }

    private void replaceContext(Context context) {
        contexts.pop();
        contexts.push(context);
    }

    private boolean asciiValue(JsonSpelling spelling) {
        return writeSeparator(consumeValue()) && writeAscii(spelling.text());
    }

    private boolean writeQuoted(JsonSpelling separator, String text) {
        if (!writeSeparator(separator) || !writeAscii(JsonSpelling.QUOTE.text())) {
            return false;
        }
        quoted.start(text);
        try {
            for (; ; ) {
                switch (quoted.advance(budget.remaining(), mode == Mode.CANONICAL)) {
                    case END -> {
                        return writeAscii(JsonSpelling.QUOTE.text());
                    }
                    case TOO_LONG -> {
                        return reject(JsonWriteResult.Kind.TEXT_LENGTH);
                    }
                    case UNESCAPED -> {
                        if (!commitUnescaped(quoted)) {
                            return false;
                        }
                    }
                    case ESCAPE -> {
                        if (!admit(quoted.escape().writtenCodePoints()) || !acceptBytes(encoding.writeEscape(quoted))) {
                            return false;
                        }
                    }
                }
            }
        } finally {
            quoted.start("");
        }
    }

    private boolean commitUnescaped(QuotedText fragment) {
        return admit(fragment.codePoints()) && acceptBytes(encoding.writeUnescaped(fragment));
    }

    private boolean writeSeparator(JsonSpelling separator) {
        return separator == JsonSpelling.NO_SEPARATOR || writeAscii(separator.text());
    }

    private boolean writeAscii(String fragment) {
        return admit(JsonSpelling.asciiWidth(fragment)) && acceptBytes(encoding.writeAscii(fragment));
    }

    private boolean acceptBytes(boolean written) {
        return written || reject(JsonWriteResult.Kind.BYTE_LIMIT);
    }

    private boolean admit(long codePoints) {
        return stage == Open.INSTANCE && (budget.take(codePoints) || reject(JsonWriteResult.Kind.TEXT_LENGTH));
    }

    private boolean reject(JsonWriteResult.Kind kind) {
        if (stage == Open.INSTANCE) {
            JsonRefusal.log(kind.rule(), Operation.WRITE);
            stage = new RefusedEmission(kind);
        }
        return false;
    }

    private static IllegalStateException invalidSequence(String message) {
        JsonRefusal.log(Rule.JSON_SYNTAX, Operation.WRITE);
        return new IllegalStateException(message);
    }
}
