package org.libprunus.ai.observation

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class PreviewObservationSpec extends Specification {

    def "released preview preserves its text and sequence without a refusal event"() {
        given:
        def log = new RefusalLogCapture(PreviewObservation.packageName)

        when:
        def released = new PreviewObservation.Released(1, PROBE)

        then:
        released.sequence() == 1
        released.text() == PROBE
        !released.toString().contains(PROBE)
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "released preview refuses #scenario with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(PreviewObservation.packageName)

        when:
        new PreviewObservation.Released(sequence, text)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule, subject)

        cleanup:
        log?.close()

        where:
        scenario           | sequence | text  || message                             | rule               | subject
        'missing text'     | 1        | null  || 'Released preview text is required' | RefusalRule.REQUIRED.label()         | 'released preview text'
        'empty text'       | 1        | ''    || 'Invalid released preview'         | RefusalRule.NONEMPTY.label()         | 'released preview text'
        'invalid sequence' | 0        | PROBE || 'Invalid released preview'         | RefusalRule.INVALID_SEQUENCE.label() | 'released preview sequence'
    }
}
