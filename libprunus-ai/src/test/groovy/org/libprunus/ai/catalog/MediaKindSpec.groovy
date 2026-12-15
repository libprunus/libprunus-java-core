package org.libprunus.ai.catalog

import spock.lang.Specification

class MediaKindSpec extends Specification {
    def "declares the registered kinds with their media types in order"() {
        expect:
        MediaKind.values().collect { [it.spelling(), it.mime()] } ==
            [['png', 'image/png'], ['jpeg', 'image/jpeg'], ['pdf', 'application/pdf']]
    }

    def "each declared media type resolves to its own kind and any other type resolves to none"() {
        expect:
        MediaKind.forMime(mime) == kind

        where:
        mime              || kind
        'image/png'       || MediaKind.PNG
        'image/jpeg'      || MediaKind.JPEG
        'application/pdf' || MediaKind.PDF
        'image/gif'       || null
        'IMAGE/PNG'       || null
        ''                || null
    }
}
