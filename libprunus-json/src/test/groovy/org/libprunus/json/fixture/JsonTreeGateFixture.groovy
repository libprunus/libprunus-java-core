package org.libprunus.json.fixture

import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonArray
import org.libprunus.json.JsonLimits
import org.libprunus.json.JsonMember
import org.libprunus.json.JsonNumber
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonReadResult
import org.libprunus.json.JsonReader
import org.libprunus.json.JsonString
import org.libprunus.json.JsonValue

final class JsonTreeGateFixture {

    static final int DEPTH_BOUND = 256
    static final long ROOMY_LENGTH = 1_000_000L

    private JsonTreeGateFixture() {}

    static JsonLimits limits(long length, int depth = DEPTH_BOUND) {
        new JsonLimits(length, depth)
    }

    static JsonObject objectOf(Object... namesAndValues) {
        def members = []
        for (int index = 0; index < namesAndValues.length; index += 2) {
            members << new JsonMember((String) namesAndValues[index], (JsonValue) namesAndValues[index + 1])
        }
        new JsonObject(members)
    }

    static JsonArray arrayOf(JsonValue... elements) {
        new JsonArray(elements.toList())
    }

    static JsonString text(String value) {
        new JsonString(value)
    }

    static JsonNumber number(String literal) {
        new JsonNumber(literal)
    }

    static String repeated(String unit, int count) {
        unit * count
    }

    static List<Integer> zeros(int count) {
        Collections.nCopies(count, 0)
    }

    static JsonArray nestedArrays(int depth, JsonValue innermostElement = null) {
        JsonArray node = new JsonArray(innermostElement == null ? [] : [innermostElement])
        for (int level = 1; level < depth; level++) {
            node = new JsonArray([node])
        }
        node
    }

    static JsonObject nestedObjects(int depth) {
        JsonObject node = new JsonObject([])
        for (int level = 1; level < depth; level++) {
            node = new JsonObject([new JsonMember('a', node)])
        }
        node
    }

    static JsonArray sharedPairs(int levels, JsonValue leaf) {
        JsonArray node = new JsonArray([leaf, leaf])
        for (int level = 1; level < levels; level++) {
            node = new JsonArray([node, node])
        }
        node
    }

    static JsonObject wideObject(String sharedPrefix, int sharedCount, String ownPrefix, int ownCount) {
        def members = []
        for (int index = 0; index < sharedCount; index++) {
            members << new JsonMember(sharedPrefix + index, number('1'))
        }
        for (int index = 0; index < ownCount; index++) {
            members << new JsonMember(ownPrefix + index, number('1'))
        }
        new JsonObject(members)
    }

    static JsonReadResult readToEnd(String jsonText, JsonLimits limits) {
        def reader = JsonReader.open(Bytes.copyOf(jsonText.getBytes('UTF-8')), limits)
        def cursor = reader.cursor()
        while (cursor.next()) {}
        reader.finish()
    }
}
