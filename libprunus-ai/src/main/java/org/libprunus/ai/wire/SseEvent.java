package org.libprunus.ai.wire;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.nio.ByteBuffer;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.bytes.BytesBuilder;

final class SseEvent implements ReceiveBoundary.Framing {

    private static final byte[] LINE_FEED = {'\n'};

    private enum Field {
        DATA("data"),
        EVENT("event");

        private final String name;

        Field(String name) {
            this.name = name;
        }
    }

    private enum Line {
        FIELD,
        OPTIONAL_SPACE,
        VALUE,
        OTHER
    }

    private final int recordBytes;
    private @Nullable BytesBuilder data;
    private @Nullable BytesBuilder eventTypeBytes;
    private Line line = Line.FIELD;
    private Field field = Field.DATA;
    private int fieldLength;
    private boolean hasData;

    SseEvent(int recordBytes) {
        this.recordBytes = recordBytes;
    }

    void ignoreLine() {
        line = Line.OTHER;
    }

    boolean requiresRetention(byte next) {
        boolean terminator = next == '\r' || next == '\n';
        return switch (line) {
            case FIELD -> field == Field.DATA && completeFieldName() && hasData && (next == ':' || terminator);
            case OPTIONAL_SPACE -> !terminator && next != ' ';
            case VALUE -> !terminator;
            case OTHER -> false;
        };
    }

    private boolean completeFieldName() {
        return fieldLength == field.name.length();
    }

    boolean append(ByteBuffer bytes, int end) {
        while (bytes.position() < end) {
            switch (line) {
                case FIELD -> {
                    if (!fieldByte(bytes.get())) {
                        return false;
                    }
                }
                case OPTIONAL_SPACE -> {
                    if (bytes.get(bytes.position()) == ' ') {
                        bytes.get();
                    }
                    line = Line.VALUE;
                }
                case VALUE -> {
                    BytesBuilder value = field == Field.DATA ? dataBuffer() : eventTypeBuffer();
                    int size = end - bytes.position();
                    if (size > recordBytes - retainedSize()) {
                        return false;
                    }
                    int limit = bytes.limit();
                    bytes.limit(end);
                    try {
                        value.append(bytes);
                    } finally {
                        bytes.limit(limit);
                    }
                }
                case OTHER -> bytes.position(end);
            }
        }
        return true;
    }

    private boolean fieldByte(byte next) {
        if (fieldLength == 0) {
            if (next == 'e') {
                field = Field.EVENT;
            } else if (next == 'd') {
                field = Field.DATA;
            } else {
                line = Line.OTHER;
                return true;
            }
        }
        if (fieldLength < field.name.length() && next == field.name.charAt(fieldLength)) {
            fieldLength++;
        } else if (completeFieldName() && next == ':') {
            line = Line.OPTIONAL_SPACE;
            return startField();
        } else {
            line = Line.OTHER;
        }
        return true;
    }

    boolean endLine() {
        boolean accepted = line != Line.FIELD || !completeFieldName() || startField();
        line = Line.FIELD;
        fieldLength = 0;
        return accepted;
    }

    Optional<String> takeEventType() {
        BytesBuilder current = eventTypeBytes;
        eventTypeBytes = null;
        if (!hasData || current == null || current.size() == 0) {
            return Optional.empty();
        }
        return Optional.of(UTF_8.decode(current.seal().asReadOnlyBuffer()).toString());
    }

    @Nullable
    Bytes takePayload() {
        if (!hasData) {
            return null;
        }
        Bytes payload = dataBuffer().seal();
        data = null;
        hasData = false;
        return payload;
    }

    private boolean startField() {
        if (field == Field.EVENT) {
            eventTypeBytes = null;
            return true;
        }
        if (hasData) {
            if (retainedSize() == recordBytes) {
                return false;
            }
            dataBuffer().append(LINE_FEED, 0, LINE_FEED.length);
        }
        hasData = true;
        return true;
    }

    void discard() {
        data = null;
        eventTypeBytes = null;
    }

    long retainedBytes() {
        return retainedSize();
    }

    private int retainedSize() {
        return (data == null ? 0 : data.size()) + (eventTypeBytes == null ? 0 : eventTypeBytes.size());
    }

    private BytesBuilder dataBuffer() {
        if (data == null) {
            data = newPayload();
        }
        return data;
    }

    private BytesBuilder eventTypeBuffer() {
        if (eventTypeBytes == null) {
            eventTypeBytes = newPayload();
        }
        return eventTypeBytes;
    }

    private BytesBuilder newPayload() {
        return BytesBuilder.withCapacityHint(0, recordBytes);
    }
}
