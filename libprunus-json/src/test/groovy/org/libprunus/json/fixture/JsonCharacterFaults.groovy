package org.libprunus.json.fixture

import java.nio.charset.StandardCharsets
import org.libprunus.json.JsonFailure
import org.libprunus.json.JsonTreeResult

final class JsonCharacterFaults {

    private static final String BACKSLASH = '\\'

    static final class Row {

        final String name
        final JsonFailure byteKind
        final JsonFailure textKind
        final JsonTreeResult.Kind treeKind
        final byte[] bytes
        final String escape
        final String programText
        final byte[] controlBytes
        final String controlEscape
        final String controlProgramText

        Row(Map<String, Object> members) {
            name = members.name
            byteKind = members.byteKind
            textKind = members.textKind
            treeKind = members.treeKind
            bytes = members.bytes
            escape = members.escape
            programText = members.programText
            controlBytes = members.controlBytes
            controlEscape = members.controlEscape
            controlProgramText = members.controlProgramText
        }

        String toString() {
            name
        }
    }

    static final List<Row> ROWS = Collections.unmodifiableList(buildRows())

    private JsonCharacterFaults() {}

    static String escapeOf(int codeUnit) {
        BACKSLASH + 'u' + String.format('%04X', codeUnit)
    }

    static String escapeOfCodePoint(int codePoint) {
        String text = Character.toString(codePoint)
        text.chars().toArray().collect { int unit -> escapeOf(unit) }.join('')
    }

    static byte[] utf8Of(int codePoint) {
        Character.toString(codePoint).getBytes(StandardCharsets.UTF_8)
    }

    static byte[] unsigned(int... values) {
        byte[] result = new byte[values.length]
        for (int index = 0; index < values.length; index++) {
            result[index] = (byte) values[index]
        }
        result
    }

    static List<Row> byteRows() {
        ROWS.findAll { Row row -> row.bytes != null }
    }

    static List<Row> escapeRows() {
        ROWS.findAll { Row row -> row.escape != null }
    }

    static List<Row> programRows() {
        ROWS.findAll { Row row -> row.programText != null }
    }

    static List<Row> encodingRows() {
        ROWS.findAll { Row row -> row.byteKind == JsonFailure.INVALID_UTF8 && row.escape == null }
    }

    private static List<Row> buildRows() {
        List<Row> rows = []
        rows << new Row(
                name: 'lone high surrogate',
                byteKind: JsonFailure.INVALID_UTF8,
                textKind: JsonFailure.UNPAIRED_SURROGATE,
                treeKind: JsonTreeResult.Kind.UNPAIRED_SURROGATE,
                bytes: unsigned(0xED, 0xA0, 0x80),
                escape: escapeOf(0xD800),
                programText: new String([0xD83D] as char[]),
                controlBytes: utf8Of(0x1F600),
                controlEscape: escapeOf(0xD83D) + escapeOf(0xDE00),
                controlProgramText: new String([0xD83D, 0xDE00] as char[]))
        rows << new Row(
                name: 'lone low surrogate',
                byteKind: JsonFailure.INVALID_UTF8,
                textKind: JsonFailure.UNPAIRED_SURROGATE,
                treeKind: JsonTreeResult.Kind.UNPAIRED_SURROGATE,
                bytes: unsigned(0xED, 0xB0, 0x80),
                escape: escapeOf(0xDC00),
                programText: new String([0xDE00] as char[]),
                controlBytes: utf8Of(0x1F600),
                controlEscape: escapeOf(0xD83D) + escapeOf(0xDE00),
                controlProgramText: new String([0xD83D, 0xDE00] as char[]))
        [
            [0xFFFE, 0xFFFD],
            [0xFFFF, 0xFFFD],
            [0xFDD0, 0xFDCF],
            [0xFDEF, 0xFDF0],
            [0x1FFFE, 0x1FFFD],
            [0x1FFFF, 0x1FFFD],
            [0x10FFFF, 0x10FFFD]
        ].each { List<Integer> pair ->
            int faulty = pair[0]
            int legal = pair[1]
            rows << new Row(
                    name: 'noncharacter U+' + Integer.toHexString(faulty).toUpperCase(Locale.ROOT),
                    byteKind: JsonFailure.NONCHARACTER,
                    textKind: JsonFailure.NONCHARACTER,
                    treeKind: JsonTreeResult.Kind.NONCHARACTER,
                    bytes: utf8Of(faulty),
                    escape: escapeOfCodePoint(faulty),
                    programText: Character.toString(faulty),
                    controlBytes: utf8Of(legal),
                    controlEscape: escapeOfCodePoint(legal),
                    controlProgramText: Character.toString(legal))
        }
        rows << new Row(
                name: 'illegal continuation byte followed by a body chunk',
                byteKind: JsonFailure.INVALID_UTF8,
                bytes: unsigned(0xE2, 0x28, 0xA1),
                controlBytes: unsigned(0xE2, 0x82, 0xAC))
        rows << new Row(
                name: 'overlong encoding',
                byteKind: JsonFailure.INVALID_UTF8,
                bytes: unsigned(0xC1, 0x81),
                controlBytes: unsigned(0x41))
        rows << new Row(
                name: 'non-shortest form',
                byteKind: JsonFailure.INVALID_UTF8,
                bytes: unsigned(0xE0, 0x9F, 0xBF),
                controlBytes: unsigned(0xDF, 0xBF))
        rows << new Row(
                name: 'code point beyond the Unicode range',
                byteKind: JsonFailure.INVALID_UTF8,
                bytes: unsigned(0xF4, 0x90, 0x80, 0x80),
                controlBytes: utf8Of(0x1F600))
        rows << new Row(
                name: 'truncated four byte character',
                byteKind: JsonFailure.INVALID_UTF8,
                bytes: unsigned(0xF0, 0x9F, 0x98),
                controlBytes: utf8Of(0x1F600))
        rows
    }
}
