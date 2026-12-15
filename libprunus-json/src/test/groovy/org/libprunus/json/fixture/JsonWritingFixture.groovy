package org.libprunus.json.fixture

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import org.libprunus.json.JsonArray
import org.libprunus.json.JsonBoolean
import org.libprunus.json.JsonMember
import org.libprunus.json.JsonNull
import org.libprunus.json.JsonNumber
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonOutput
import org.libprunus.json.JsonString
import org.libprunus.json.JsonValue
import org.libprunus.json.JsonWriteResult
import org.libprunus.json.JsonWriter

final class JsonWritingFixture {

    static final String BACKSLASH = '\\'
    static final long AMPLE_BUDGET = 1_000_000L

    private JsonWritingFixture() {}

    static JsonMember member(String name, JsonValue value) {
        new JsonMember(name, value)
    }

    static JsonObject object(JsonMember... members) {
        new JsonObject(members.toList())
    }

    static JsonArray array(JsonValue... elements) {
        new JsonArray(elements.toList())
    }

    static JsonString text(String value) {
        new JsonString(value)
    }

    static JsonNumber number(String literal) {
        new JsonNumber(literal)
    }

    static String codePoint(int codePoint) {
        new String(Character.toChars(codePoint))
    }

    static String unicodeEscape(int unit) {
        BACKSLASH + 'u' + String.format('%04x', unit)
    }

    static int codePointCount(String text) {
        text.codePointCount(0, text.length())
    }

    static List<Integer> controlCodePoints() {
        (0..31).toList()
    }

    static List<String> controlEscapes() {
        controlCodePoints().collect { int unit ->
            switch (unit) {
                case 8: return BACKSLASH + 'b'
                case 9: return BACKSLASH + 't'
                case 10: return BACKSLASH + 'n'
                case 12: return BACKSLASH + 'f'
                case 13: return BACKSLASH + 'r'
                default: return unicodeEscape(unit)
            }
        }
    }

    static JsonWriteResult canonical(JsonValue root, long budget = AMPLE_BUDGET) {
        JsonWriter.canonical(root, budget, JsonOutput.bytes())
    }

    static byte[] writtenBytes(JsonWriteResult result) {
        ((JsonWriteResult.Written) result).utf8().toArray()
    }

    static String writtenText(JsonWriteResult result) {
        new String(writtenBytes(result), StandardCharsets.UTF_8)
    }

    static String canonicalText(JsonValue root) {
        writtenText(canonical(root))
    }

    static byte[] sha256(byte[] content) {
        MessageDigest.getInstance('SHA-256').digest(content)
    }

    static byte[] utf8(String text) {
        text.getBytes(StandardCharsets.UTF_8)
    }

    static boolean startsWith(byte[] whole, byte[] prefix) {
        prefix.length <= whole.length && Arrays.equals(Arrays.copyOf(whole, prefix.length), prefix)
    }

    static List<Map<String, Object>> budgetRows() {
        def emojiRun = codePoint(0x1F600) * 3
        [
            row('value run', object(member('k', text('abcdef'))), '{"k":"abcdef"}', 12, 6, 6),
            row('key run', object(member('abcdef', number('1'))), '{"abcdef":1}', 8, 2, 2),
            row(
            'short escape',
            object(member('k', text('ab' + codePoint(10) + 'cd'))),
            '{"k":"ab' + BACKSLASH + 'ncd"}',
            10,
            8,
            8),
            row(
            'hexadecimal escape',
            object(member('k', text('ab' + codePoint(1) + 'cd'))),
            '{"k":"ab' + unicodeEscape(1) + 'cd"}',
            14,
            8,
            8),
            row('closing brace', object(member('k', number('1'))), '{"k":1}', 7, 6, 6),
            row('number literal', array(number('1234567')), '[1234567]', 8, 1, 1),
            row('comma separator', array(number('1'), number('2')), '[1,2]', 3, 2, 2),
            row('four-byte run', array(text(emojiRun)), '["' + emojiRun + '"]', 8, 2, 2),
            row('opening quote', array(text('a')), '["a"]', 2, 1, 1),
            row('colon', object(member('k', number('1'))), '{"k":1}', 5, 4, 4)
        ]
    }

    private static Map<String, Object> row(
            String name, JsonValue root, String text, int refusedEnd, int lower, int upper) {
        [name: name, root: root, text: text, refusedEnd: refusedEnd, lower: lower, upper: upper]
    }

    static JsonObject wideReversedObject(int width) {
        def members = new ArrayList<JsonMember>(width)
        for (int index = width - 1; index >= 0; index--) {
            members << member('shared-prefix-' + String.format('%08d', index), number('1'))
        }
        new JsonObject(members)
    }
}
