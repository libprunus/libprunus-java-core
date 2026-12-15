package org.libprunus.json.fixture

import static org.libprunus.json.fixture.JsonTreeGateFixture.repeated
import static org.libprunus.json.fixture.JsonTreeGateFixture.text

import org.libprunus.json.JsonArray
import org.libprunus.json.JsonBoolean
import org.libprunus.json.JsonMember
import org.libprunus.json.JsonNull
import org.libprunus.json.JsonNumber
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonString
import org.libprunus.json.JsonValue

final class JsonTreeFixture {

    static final String CONTROL_CHARACTER = '\u0001'

    private JsonTreeFixture() {}

    static int cachedHash(JsonValue container) {
        containerAttribute(container, 'hash')
    }

    static boolean cachedHashIsZero(JsonValue container) {
        containerAttribute(container, 'hashIsZero')
    }

    private static Object containerAttribute(JsonValue container, String field) {
        container.metaClass.getAttribute(container.getClass().getSuperclass(), container, field, false)
    }

    static List<JsonMember> objectMembers(JsonValue secondValue = new JsonString('b')) {
        [new JsonMember('z', new JsonString('a')), new JsonMember('a', secondValue)]
    }

    static List<JsonValue> arrayElements(JsonValue secondElement = JsonNull.NULL) {
        [new JsonString('a'), secondElement]
    }

    static final int SHARED_DEPTH = 40

    static JsonArray arrayDag(JsonValue leaf, int depth = SHARED_DEPTH) {
        JsonValue node = leaf
        for (int level = 0; level < depth; level++) {
            node = new JsonArray([node, node])
        }
        (JsonArray) node
    }

    static JsonArray arrayNonAdjacentDag(JsonValue leaf, int depth = SHARED_DEPTH) {
        JsonValue node = leaf
        for (int level = 0; level < depth; level++) {
            node = new JsonArray([node, new JsonString('between' + level), node])
        }
        (JsonArray) node
    }

    static JsonObject objectDag(JsonValue leaf, int depth = SHARED_DEPTH) {
        JsonValue node = leaf
        for (int level = 0; level < depth; level++) {
            node = new JsonObject([new JsonMember('first', node), new JsonMember('second', node)])
        }
        (JsonObject) node
    }

    static JsonObject objectNonAdjacentDag(JsonValue leaf, int depth = SHARED_DEPTH) {
        JsonValue node = leaf
        for (int level = 0; level < depth; level++) {
            node = new JsonObject([
                new JsonMember('first', node),
                new JsonMember('between', new JsonString('between' + level)),
                new JsonMember('third', node)
            ])
        }
        (JsonObject) node
    }

    static List<JsonValue> variants() {
        [
            new JsonObject(objectMembers()),
            new JsonArray(arrayElements()),
            new JsonString('a'),
            new JsonNumber('0'),
            JsonBoolean.TRUE,
            JsonNull.NULL
        ]
    }

    static JsonObject floodTree(List<String> names) {
        new JsonObject(names.indexed().collect { int index, String name -> new JsonMember(name, new JsonNumber(String.valueOf(index))) })
    }

    static JsonObject controlTree(long leadingAscii, String tail, List<JsonMember> extraMembers) {
        def members = [
            new JsonMember('x', text(repeated('a', (int) leadingAscii) + CONTROL_CHARACTER + tail)),
            new JsonMember('y', JsonBoolean.TRUE)
        ]
        members.addAll(extraMembers)
        new JsonObject(members)
    }
}
