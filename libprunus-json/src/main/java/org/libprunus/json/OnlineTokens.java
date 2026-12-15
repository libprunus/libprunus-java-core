package org.libprunus.json;

import java.util.ArrayList;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonRefusal.Operation;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.exc.StreamConstraintsException;

final class OnlineTokens implements JsonCursor.Delegate {

    private sealed interface Stage permits Reading, Trailer, Exhausted, Finished {}

    private record Reading(JsonParser parser) implements Stage {}

    private record Trailer(JsonParser parser, long rootEnd) implements Stage {}

    private record Exhausted(JsonReadResult result) implements Stage {}

    private record Finished(JsonReadResult result) implements Stage {}

    private enum Delivery {
        VISIBLE,
        DISCARD
    }

    private final JsonLimits limits;
    private final Bytes input;
    private final ReadOrigins origins = new ReadOrigins();
    private final DuplicateNames duplicateNames = new DuplicateNames();
    private final Utf8Reader reader;

    enum Duplicates {
        IMMEDIATE,
        AFTER_SYNTAX
    }

    private sealed interface Deferred permits Boundary, Member {}

    private enum Boundary implements Deferred {
        OPEN,
        CLOSE
    }

    private record Member(String name, LineColumn location) implements Deferred {
        @Override
        public String toString() {
            return "Member";
        }
    }

    private final @Nullable ArrayList<Deferred> deferred;
    private Stage stage;
    private @Nullable JsonToken token;
    private @Nullable String text;
    private @Nullable LineColumn position;
    private long tokenOffset = -1;
    private long sourceStart = -1;
    private long sourceEnd = -1;
    private int depth;

    OnlineTokens(Utf8ChunkSource source, Bytes input, JsonLimits limits) {
        this(source, input, limits, Duplicates.IMMEDIATE);
    }

    OnlineTokens(Utf8ChunkSource source, Bytes input, JsonLimits limits, Duplicates duplicates) {
        deferred = switch (duplicates) {
            case IMMEDIATE -> null;
            case AFTER_SYNTAX -> new ArrayList<>();
        };
        this.limits = limits;
        this.input = Objects.requireNonNull(input);
        reader = new Utf8Reader(source, limits, origins);
        stage = new Reading(JacksonInput.open(reader, limits));
    }

    @Override
    public boolean next() {
        return advance(Delivery.VISIBLE);
    }

    @Override
    public JsonToken token() {
        JsonToken current = token;
        if (current == null) {
            throw new IllegalStateException("cursor has no current token");
        }
        return current;
    }

    @Override
    public String text() {
        String current = text;
        if (current == null) {
            throw new IllegalStateException("token has no text");
        }
        return current;
    }

    @Override
    public LineColumn position() {
        LineColumn current = position;
        if (current == null) {
            throw new IllegalStateException("cursor has no current token");
        }
        return current;
    }

    @Override
    public @Nullable JsonStringSpan stringSpan() {
        return sourceStart < 0 ? null : new JsonStringSpan(input, sourceStart, sourceEnd);
    }

    @Override
    public boolean skipValue() {
        requireUnfinished();
        JsonToken opener = token();
        if (!JsonCursor.isOpeningValueToken(opener)) {
            return true;
        }
        int containerDepth = depth;
        do {
            if (!advance(Delivery.DISCARD)) {
                return false;
            }
        } while (depth >= containerDepth);
        JsonToken closer = opener == JsonToken.START_OBJECT ? JsonToken.END_OBJECT : JsonToken.END_ARRAY;
        publish(closer, null, tokenOffset, -1, -1);
        return true;
    }

    @Override
    public @Nullable RetainedRange retainValue() {
        requireUnfinished();
        JsonToken start = token();
        boolean container = JsonCursor.isOpeningValueToken(start);
        RetainedTokens retained = new RetainedTokens(limits, input);
        retained.append(start, text, position(), sourceStart, sourceEnd);
        if (container) {
            int containerDepth = depth;
            do {
                if (!advance(Delivery.VISIBLE)) {
                    return null;
                }
                retained.append(token(), text, position(), sourceStart, sourceEnd);
            } while (depth >= containerDepth);
        }
        return retained.seal();
    }

    void stop() {
        if (stage instanceof Reading || stage instanceof Trailer)
            terminate(new JsonReadResult.Rejected(JsonFailure.TEXT_LENGTH, position()));
    }

    JsonReadResult finish() {
        if (stage instanceof Finished finished) {
            return finished.result();
        }
        while (advance(Delivery.DISCARD)) {}
        JsonReadResult result = ((Exhausted) stage).result();
        stage = new Finished(result);
        return result;
    }

    private void requireUnfinished() {
        if (stage instanceof Finished) {
            throw new IllegalStateException("reader is finished");
        }
    }

    private boolean advance(Delivery delivery) {
        return switch (stage) {
            case Reading reading -> advanceRoot(reading.parser(), delivery);
            case Trailer trailer -> checkTrailer(trailer);
            case Exhausted ignored -> false;
            case Finished ignored -> throw new IllegalStateException("reader is finished");
        };
    }

    private boolean advanceRoot(JsonParser parser, Delivery delivery) {
        long quotedStart = -1;
        try {
            tools.jackson.core.JsonToken next = parser.nextToken();
            if (next == null) {
                ReadFault boundary = reader.boundary();
                return boundary == null ? reject(JsonFailure.JSON_SYNTAX, origins.offset()) : reject(boundary);
            }

            long start = parser.currentTokenLocation().getCharOffset();
            JsonToken kind = adapt(next);
            String payload = null;
            switch (kind) {
                case MEMBER_NAME -> {
                    String name = Objects.requireNonNull(parser.currentName());
                    ReadFault fault = memberNameFault(start, name);
                    if (fault != null) {
                        return reject(fault);
                    }
                    payload = name;
                }
                case STRING -> {
                    quotedStart = start;
                    if (delivery == Delivery.VISIBLE) {
                        payload = parser.getString();
                    } else {
                        parser.finishToken();
                    }
                    ReadFault fault = origins.quotedFault(start);
                    if (fault != null) {
                        return reject(fault);
                    }
                }
                case NUMBER -> {
                    if (delivery == Delivery.VISIBLE) {
                        String literal = parser.getString();
                        payload = literal;
                    }
                }
                case START_OBJECT, START_ARRAY -> {
                    if (!limits.permitsContainerAtDepth(depth)) {
                        return reject(JsonFailure.NESTING_DEPTH, start);
                    }
                    depth++;
                    boundary(kind);
                }
                case END_OBJECT, END_ARRAY -> {
                    depth--;
                    boundary(kind);
                }
                case TRUE, FALSE, NULL -> {}
            }

            if (kind == JsonToken.STRING || kind == JsonToken.MEMBER_NAME) {
                if (delivery == Delivery.VISIBLE) {
                    publish(kind, payload, start, origins.firstQuotedByteStart(), origins.firstQuotedByteEnd());
                }
                origins.discardFirstQuotedSpan();
            } else if (delivery == Delivery.VISIBLE) {
                publish(kind, payload, start, -1, -1);
            }
            tokenOffset = start;

            if (depth == 0) {
                stage = new Trailer(parser, parser.currentLocation().getCharOffset());
            }
            origins.discardBefore(start);
            return true;
        } catch (StreamConstraintsException failure) {
            return rejectConstraint(parser);
        } catch (JacksonException failure) {
            return rejectParser(parser, quotedStart);
        }
    }

    private void publish(JsonToken kind, @Nullable String payload, long offset, long byteStart, long byteEnd) {
        token = kind;
        text = payload;
        position = origins.position(offset);
        sourceStart = byteStart;
        sourceEnd = byteEnd;
    }

    private boolean checkTrailer(Trailer trailer) {
        long rootEnd = trailer.rootEnd();
        long trailing = origins.firstNonWhitespaceFrom(rootEnd);
        if (trailing < origins.offset()) {
            return reject(JsonFailure.JSON_SYNTAX, trailing);
        }
        JsonParser parser = trailer.parser();
        try {
            parser.nextToken();
        } catch (StreamConstraintsException failure) {
            return rejectConstraint(parser);
        } catch (JacksonException failure) {
            long start = origins.firstNonWhitespaceFrom(rootEnd);
            if (start < origins.offset()) {
                return reject(JsonFailure.JSON_SYNTAX, start);
            }
            ReadFault boundary = reader.boundary();
            return boundary == null ? reject(JsonFailure.JSON_SYNTAX, origins.offset()) : reject(boundary);
        }

        trailing = origins.firstNonWhitespaceFrom(rootEnd);
        if (trailing < origins.offset()) {
            return reject(JsonFailure.JSON_SYNTAX, trailing);
        }
        ReadFault boundary = reader.boundary();
        if (boundary != null) {
            return reject(boundary);
        }
        var repeated = duplicate();
        if (repeated != null) {
            JsonRefusal.log(JsonFailure.DUPLICATE_MEMBER.rule(), Operation.READ);
            terminate(new JsonReadResult.Rejected(JsonFailure.DUPLICATE_MEMBER, repeated));
        } else terminate(new JsonReadResult.Accepted());
        return false;
    }

    private @Nullable ReadFault memberNameFault(long start, String name) {
        ReadFault fault = origins.quotedFault(start);
        if (fault != null) {
            return fault;
        }
        if (deferred != null) deferred.add(new Member(name, origins.position(origins.firstQuotedOpeningOffset())));
        else if (!duplicateNames.add(name))
            return new ReadFault(JsonFailure.DUPLICATE_MEMBER, origins.firstQuotedOpeningOffset());
        return null;
    }

    private void boundary(JsonToken kind) {
        if (deferred == null) duplicateNames.containerBoundary(kind, true);
        else if (kind == JsonToken.START_OBJECT) deferred.add(Boundary.OPEN);
        else if (kind == JsonToken.END_OBJECT) deferred.add(Boundary.CLOSE);
    }

    private @Nullable LineColumn duplicate() {
        if (deferred != null)
            for (var event : deferred) {
                switch (event) {
                    case Boundary.OPEN -> duplicateNames.pushObject();
                    case Boundary.CLOSE -> duplicateNames.popObject();
                    case Member member -> {
                        if (!duplicateNames.add(member.name())) return member.location();
                    }
                }
            }
        return null;
    }

    private boolean rejectParser(JsonParser parser, long quotedStart) {
        if (parser.currentToken() == tools.jackson.core.JsonToken.PROPERTY_NAME) {
            long nameOffset = origins.firstQuotedOpeningOffset();
            if (nameOffset > tokenOffset) {
                ReadFault fault = memberNameFault(nameOffset, Objects.requireNonNull(parser.currentName()));
                if (fault != null) {
                    return reject(fault);
                }
            }
        }
        if (quotedStart >= 0) {
            ReadFault fault = origins.quotedFault(quotedStart);
            if (fault != null) {
                return reject(fault);
            }
        }

        long currentOffset = parser.currentLocation().getCharOffset();
        ReadFault boundary = reader.boundary();
        if (reader.endDelivered() && currentOffset >= origins.offset()) {
            return boundary == null
                    ? rejectAfterQuotedFaults(JsonFailure.JSON_SYNTAX, origins.offset())
                    : rejectAfterQuotedFaults(boundary.kind(), boundary.utf16Offset());
        }
        return rejectAfterQuotedFaults(JsonFailure.JSON_SYNTAX, currentOffset - 1);
    }

    private boolean rejectConstraint(JsonParser parser) {
        ReadFault boundary = reader.boundary();
        if (boundary != null && boundary.kind() == JsonFailure.TEXT_LENGTH) {
            return rejectAfterQuotedFaults(boundary.kind(), boundary.utf16Offset());
        }
        return rejectAfterQuotedFaults(
                JsonFailure.TEXT_LENGTH, parser.currentLocation().getCharOffset());
    }

    private boolean rejectAfterQuotedFaults(JsonFailure kind, long offset) {
        ReadFault fault = origins.firstQuotedFaultBefore(offset);
        return fault == null ? reject(kind, offset) : reject(fault);
    }

    private boolean reject(ReadFault fault) {
        return reject(fault.kind(), fault.utf16Offset());
    }

    private boolean reject(JsonFailure kind, long offset) {
        JsonRefusal.log(kind.rule(), Operation.READ);
        long boundedOffset = Math.max(0, Math.min(offset, origins.offset()));
        terminate(new JsonReadResult.Rejected(kind, origins.position(boundedOffset)));
        return false;
    }

    private void terminate(JsonReadResult result) {
        JsonParser parser = switch (stage) {
            case Reading reading -> reading.parser();
            case Trailer trailer -> trailer.parser();
            case Exhausted ignored -> throw new IllegalStateException("reader is exhausted");
            case Finished ignored -> throw new IllegalStateException("reader is finished");
        };
        stage = new Exhausted(result);
        try {
            parser.close();
        } finally {
            reader.close();
            duplicateNames.clear();
            if (deferred != null) deferred.clear();
            origins.clear();
        }
    }

    private static JsonToken adapt(tools.jackson.core.JsonToken token) {
        return switch (token) {
            case START_OBJECT -> JsonToken.START_OBJECT;
            case END_OBJECT -> JsonToken.END_OBJECT;
            case START_ARRAY -> JsonToken.START_ARRAY;
            case END_ARRAY -> JsonToken.END_ARRAY;
            case PROPERTY_NAME -> JsonToken.MEMBER_NAME;
            case VALUE_STRING -> JsonToken.STRING;
            case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> JsonToken.NUMBER;
            case VALUE_TRUE -> JsonToken.TRUE;
            case VALUE_FALSE -> JsonToken.FALSE;
            case VALUE_NULL -> JsonToken.NULL;
            case NOT_AVAILABLE, VALUE_EMBEDDED_OBJECT -> throw new IllegalStateException("unexpected parser token");
        };
    }
}
