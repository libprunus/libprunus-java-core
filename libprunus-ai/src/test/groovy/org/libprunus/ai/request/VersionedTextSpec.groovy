package org.libprunus.ai.request


import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class VersionedTextSpec extends Specification {
    def "retains instruction text at the maximum UTF-16 length"() {
        given:
        def version = new InstructionVersion('kites/system/1')
        def atLimit = 'a'.repeat(Bytes.MAXIMUM_SIZE - 1) + 'z'

        when:
        def entry = new VersionedText(version, atLimit)

        then:
        verifyAll {
            boolean textMatches = entry.text() == atLimit
            textMatches
            entry.version() == version
        }
    }

    def "rejects text one UTF-16 unit beyond the construction limit"() {
        given:
        def version = new InstructionVersion('kites/system/1')
        def overLimit = 'a'.repeat(Bytes.MAXIMUM_SIZE + 1)

        when:
        new VersionedText(version, overLimit)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Text exceeds the UTF-16 length limit'
    }
    def "rendering versioned instructions omits the instruction text"() {
        given:
        def marker = 'private kite inventory'
        def text = new VersionedText(new InstructionVersion('catalog/1'), marker)

        when:
        def rendered = text.toString()

        then:
        !rendered.contains(marker)
    }
}
