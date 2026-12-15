package org.libprunus.json.fixture

import java.nio.charset.StandardCharsets
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonCursor
import org.libprunus.json.JsonLimits
import org.libprunus.json.JsonReadResult
import org.libprunus.json.JsonReader
import org.libprunus.json.JsonToken
import org.libprunus.json.JsonTokenRange

final class JsonReaderFixture {

    static final long RETAINED_BUDGET = 40_000L
    static final JsonLimits ROOMY = new JsonLimits(100_000L, 64)
    static final List<Integer> ENCODING_CHUNK_SIZES = List.of(1, 3, 4096)

    static final class Seen {

        final JsonToken token
        final String text
        final long line
        final long column

        Seen(JsonToken token, String text, long line, long column) {
            this.token = token
            this.text = text
            this.line = line
            this.column = column
        }

        String toString() {
            "${token}(${text})@${line}:${column}"
        }
    }

    private JsonReaderFixture() {}

    static Bytes bytesOf(byte[] content) {
        Bytes.copyOf(content)
    }

    static byte[] utf8(String text) {
        text.getBytes(StandardCharsets.UTF_8)
    }

    static Bytes utf8Bytes(String text) {
        Bytes.copyOf(utf8(text))
    }

    static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        parts.each { byte[] part -> output.write(part, 0, part.length) }
        output.toByteArray()
    }

    static String deliverAll(Reader reader, int requestLength) {
        StringBuilder delivered = new StringBuilder()
        char[] target = new char[requestLength]
        int stalls = 0
        while (true) {
            int count = reader.read(target, 0, requestLength)
            if (count < 0) {
                break
            }
            assert count > 0 || ++stalls < 3
            delivered.append(target, 0, count)
        }
        delivered.toString()
    }

    static JsonReader open(String text, JsonLimits limits = ROOMY) {
        JsonReader.open(utf8Bytes(text), limits)
    }

    static JsonReader open(byte[] content, JsonLimits limits = ROOMY) {
        JsonReader.open(bytesOf(content), limits)
    }

    static boolean carriesText(JsonToken token) {
        token == JsonToken.MEMBER_NAME || token == JsonToken.STRING || token == JsonToken.NUMBER
    }

    static List<Seen> drain(JsonCursor cursor) {
        List<Seen> seen = []
        while (cursor.next()) {
            seen << observe(cursor)
        }
        seen
    }

    static Seen observe(JsonCursor cursor) {
        JsonToken token = cursor.token()
        def position = cursor.position()
        new Seen(token, carriesText(token) ? cursor.text() : null, position.line(), position.column())
    }

    static List<JsonToken> tokensOf(List<Seen> seen) {
        seen.collect { Seen item -> item.token }
    }

    static long columnOfFirst(String text, String marker) {
        int index = text.indexOf(marker)
        assert index >= 0
        text.codePointCount(0, index) + 1L
    }

    static JsonReadResult.Rejected rejection(JsonReadResult result) {
        assert result instanceof JsonReadResult.Rejected
        (JsonReadResult.Rejected) result
    }

    static Set<Object> reachable(Object root) {
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>())
        LinkedList<Object> pending = new LinkedList<Object>()
        pending.add(root)
        while (!pending.isEmpty()) {
            Object node = pending.removeFirst()
            if (node == null || !visited.add(node)) {
                continue
            }
            if (node instanceof Object[]) {
                ((Object[]) node).each { Object element -> pending.add(element) }
            } else if (node instanceof Map) {
                ((Map) node).each { Object key, Object value ->
                    pending.add(key)
                    pending.add(value)
                }
            } else if (node instanceof Iterable) {
                ((Iterable) node).each { Object element -> pending.add(element) }
            } else if (isOpaque(node)) {
                continue
            } else {
                node.metaClass.properties.each { MetaProperty property ->
                    if (property.name != 'class' && property.name != 'metaClass') {
                        pending.add(node.metaClass.getProperty(node, property.name))
                    }
                }
            }
        }
        visited
    }

    private static boolean isOpaque(Object node) {
        node instanceof CharSequence || node instanceof Number || node instanceof Boolean
                || node instanceof Character || node instanceof Class || node instanceof Enum
                || isPrimitiveArray(node)
    }

    private static boolean isPrimitiveArray(Object node) {
        node instanceof byte[] || node instanceof int[] || node instanceof long[] || node instanceof char[]
                || node instanceof short[] || node instanceof boolean[]
    }

    static JsonTokenRange retainElements(int count) {
        def cursor = open('[' + ('0,' * (count - 1)) + '0]', new JsonLimits(RETAINED_BUDGET, 4)).cursor()
        cursor.next()
        cursor.retainValue()
    }
}
