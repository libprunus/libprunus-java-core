package org.libprunus.crypto.zip

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.crypto.zip.ZipWriterRule.UNIQUE_ENTRY_NAMES
import static org.libprunus.crypto.zip.fixture.JdkOracles.sha256Hex

import java.util.logging.Level
import org.libprunus.crypto.zip.fixture.JulRefusalLog
import spock.lang.ResourceLock
import spock.lang.Specification

class EntryNamesSpec extends Specification {

    private static final int MAXIMUM_NAME_BYTES = 65_535
    private static final int TWO_BYTE_CHARACTERS_AT_LIMIT = MAXIMUM_NAME_BYTES.intdiv(2)
    private static final String THREE_BYTE_NAME_AT_LIMIT = "€" * 21_845
    private static final String FOUR_BYTE_NAME_AT_LIMIT = "😀" * 16_383 + "aaa"

    def "admit encodes a name with #width-byte characters at the UTF-8 field limit"() {
        given:
        def entryNames = new EntryNames(Set.of(UNIQUE_ENTRY_NAMES))
        byte[] expected = name.getBytes(UTF_8)

        when:
        def encoded = entryNames.admit(name)

        then:
        encoded.length == MAXIMUM_NAME_BYTES
        sha256Hex(encoded) == sha256Hex(expected)
        entryNames.admitted == Set.of(name)

        where:
        width | name
        2     | "é" * TWO_BYTE_CHARACTERS_AT_LIMIT + "x"
        3     | THREE_BYTE_NAME_AT_LIMIT
        4     | FOUR_BYTE_NAME_AT_LIMIT
    }

    @ResourceLock("org.libprunus.crypto.zip")
    def "admit refuses a name with #width-byte characters one byte beyond the UTF-8 field limit"() {
        given:
        def entryNames = new EntryNames(Set.of(UNIQUE_ENTRY_NAMES))
        def refusalLog = new JulRefusalLog()

        when:
        entryNames.admit(nameAtLimit + "a")

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == "Not a valid entry name: it is longer than 65535 UTF-8 bytes"
        entryNames.admitted.isEmpty()
        refusalLog.events() == [[Level.FINE, "ZIP write refused: rule=entry-name-utf8-length operation=add", null]]

        cleanup:
        refusalLog?.close()

        where:
        width | nameAtLimit
        3     | THREE_BYTE_NAME_AT_LIMIT
        4     | FOUR_BYTE_NAME_AT_LIMIT
    }
}
