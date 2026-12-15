package org.libprunus.ai.request

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class MediaTypeSpec extends Specification {
    private static final int MAXIMUM_COMPONENT_LENGTH = 127

    def "retains the canonical media type for #input"() {
        when:
        def media = new MediaType(input)

        then:
        media.mime() == expected

        where:
        input                                        || expected
        'image/png'                                  || 'image/png'
        'IMAGE/PnG'                                  || 'image/png'
        'image/' + 'a'.repeat(MAXIMUM_COMPONENT_LENGTH) || 'image/' + 'a'.repeat(MAXIMUM_COMPONENT_LENGTH)
    }

    def "refuses malformed media type #scenario"() {
        given:
        def log = new RefusalLogCapture()

        when:
        new MediaType(input)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid media type'
        log.assertRefusal(RefusalRule.INVALID_INPUT.label(), 'media type')

        cleanup:
        log?.close()

        where:
        scenario           | input
        'missing slash'    | 'image'
        'empty subtype'    | 'image/'
        'empty type'       | '/png'
        'embedded space'   | 'image/p ng'
        'oversized subtype' | 'image/' + 'a'.repeat(MAXIMUM_COMPONENT_LENGTH + 1)
    }
}
