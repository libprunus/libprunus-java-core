package org.libprunus.document.template

import spock.lang.Specification

class RefusedMarkerSpec extends Specification {
    def 'a named marker gives its name and equals another with the same name only'() {
        given:
        def marker = new RefusedMarker.Named('batch')

        expect:
        verifyAll {
            marker.name() == 'batch'
            marker == new RefusedMarker.Named('batch')
            marker != new RefusedMarker.Named('other')
            marker != new RefusedMarker.Unnamed()
        }
    }

    def 'a marker refused in an open part gives its own name and the open part'() {
        given:
        def marker = new RefusedMarker.InOpenPart('row', 'batch')

        expect:
        verifyAll {
            marker.name() == 'row'
            marker.openPart() == 'batch'
            marker == new RefusedMarker.InOpenPart('row', 'batch')
            marker != new RefusedMarker.InOpenPart('batch', 'row')
            marker != new RefusedMarker.Named('row')
        }
    }

    def 'an unnamed marker equals every other unnamed marker and no named one'() {
        expect:
        verifyAll {
            new RefusedMarker.Unnamed() == new RefusedMarker.Unnamed()
            new RefusedMarker.Unnamed() != new RefusedMarker.Named('')
        }
    }
}
