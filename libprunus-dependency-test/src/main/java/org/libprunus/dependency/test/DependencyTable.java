package org.libprunus.dependency.test;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toUnmodifiableMap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonCursor;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonReadResult;
import org.libprunus.json.JsonReader;
import org.libprunus.json.JsonToken;

final class DependencyTable {

    static final Path LOCATION = Path.of("config", "build-guards", "dependencies.json");

    private DependencyTable() {}

    static Map<Unit, List<Unit>> read(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            var reader = JsonReader.open(Bytes.copyOf(input.readNBytes(Bytes.MAXIMUM_SIZE + 1)), new JsonLimits());
            var cursor = reader.cursor();
            expectNext(cursor, JsonToken.START_OBJECT);
            var rows = new LinkedHashMap<Unit, List<Unit>>();
            var fields = EnumSet.noneOf(Field.class);
            while (advance(cursor) != JsonToken.END_OBJECT) {
                switch (readField(cursor, fields)) {
                    case SCHEMA_VERSION -> {
                        expectNext(cursor, JsonToken.NUMBER);
                        if (!cursor.text().equals("1")) {
                            throw invalid("schemaVersion must be 1");
                        }
                    }
                    case UNITS -> readRows(cursor, rows);
                    case UNIT, DEPENDS_ON -> throw invalid("unexpected table field");
                }
            }
            if (fields.size() != 2 || !(reader.finish() instanceof JsonReadResult.Accepted)) {
                throw invalid("expected a complete table with schemaVersion and units");
            }
            rows.forEach((origin, targets) -> targets.forEach(target -> {
                if (!rows.containsKey(target)) {
                    throw invalid(origin + " -> " + target + " has no listed target unit");
                }
            }));
            return rows;
        }
    }

    private static void readRows(JsonCursor cursor, Map<Unit, List<Unit>> rows) {
        expectNext(cursor, JsonToken.START_ARRAY);
        String previous = "";
        while (advance(cursor) != JsonToken.END_ARRAY) {
            require(cursor, JsonToken.START_OBJECT);
            var row = readRow(cursor);
            var unit = row.getKey();
            requireIncreasing(previous, unit.toString(), "units");
            previous = unit.toString();
            rows.put(unit, row.getValue());
        }
    }

    private static Map.Entry<Unit, List<Unit>> readRow(JsonCursor cursor) {
        var fields = EnumSet.noneOf(Field.class);
        String unit = "";
        List<Unit> targets = List.of();
        while (advance(cursor) != JsonToken.END_OBJECT) {
            switch (readField(cursor, fields)) {
                case UNIT -> {
                    expectNext(cursor, JsonToken.STRING);
                    unit = cursor.text();
                }
                case DEPENDS_ON -> targets = readTargets(cursor);
                case SCHEMA_VERSION, UNITS -> throw invalid("unexpected unit field");
            }
        }
        if (fields.size() != 2) {
            throw invalid("expected unit and dependsOn");
        }
        return Map.entry(Unit.parse(unit), targets);
    }

    private static List<Unit> readTargets(JsonCursor cursor) {
        expectNext(cursor, JsonToken.START_ARRAY);
        var targets = new ArrayList<Unit>();
        String previous = "";
        while (advance(cursor) != JsonToken.END_ARRAY) {
            require(cursor, JsonToken.STRING);
            String target = cursor.text();
            requireIncreasing(previous, target, "dependsOn");
            previous = target;
            targets.add(Unit.parse(target));
        }
        return targets;
    }

    private static Field readField(JsonCursor cursor, Set<Field> fields) {
        require(cursor, JsonToken.MEMBER_NAME);
        var field = Field.BY_NAME.get(cursor.text());
        if (field == null) {
            throw invalid("unknown object field");
        }
        if (!fields.add(field)) {
            throw invalid("duplicate object field");
        }
        return field;
    }

    private static JsonToken advance(JsonCursor cursor) {
        if (!cursor.next()) {
            throw invalid("invalid or incomplete JSON");
        }
        return cursor.token();
    }

    private static void expectNext(JsonCursor cursor, JsonToken expected) {
        advance(cursor);
        require(cursor, expected);
    }

    private static void require(JsonCursor cursor, JsonToken expected) {
        if (cursor.token() != expected) {
            throw invalid("expected " + expected);
        }
    }

    private static void requireIncreasing(String previous, String current, String field) {
        if (previous.compareTo(current) >= 0) {
            throw invalid(field + " must be sorted and unique at " + current);
        }
    }

    private static AssertionError invalid(String problem) {
        return new AssertionError(LOCATION + ": " + problem);
    }

    private enum Field {
        SCHEMA_VERSION("schemaVersion"),
        UNITS("units"),
        UNIT("unit"),
        DEPENDS_ON("dependsOn");

        private static final Map<String, Field> BY_NAME =
                Arrays.stream(values()).collect(toUnmodifiableMap(field -> field.wireName, identity()));

        private final String wireName;

        Field(String wireName) {
            this.wireName = wireName;
        }
    }

    record Unit(String projectPath, String sourceSet, String packageName) {

        static Unit parse(String value) {
            String[] parts = value.split("/", 3);
            if (parts.length != 3 || !parts[0].startsWith(":") || parts[1].isBlank() || parts[2].isBlank()) {
                throw invalid("invalid unit " + value);
            }
            return new Unit(parts[0], parts[1], parts[2]);
        }

        @Override
        public String toString() {
            return projectPath + "/" + sourceSet + "/" + packageName;
        }
    }
}
