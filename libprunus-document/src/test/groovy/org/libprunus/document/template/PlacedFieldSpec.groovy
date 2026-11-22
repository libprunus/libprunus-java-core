package org.libprunus.document.template

import static org.libprunus.document.template.fixture.Positions.at

import org.libprunus.document.template.fixture.PlacedFieldBuilder
import spock.lang.Specification

class PlacedFieldSpec extends Specification {

    def "a text field keeps the places it was built with when the source list changes afterwards"() {
        given:
        def places = [at(1, 1)]
        def field = new PlacedField.Text('code', places)

        when:
        places << at(2, 2)

        then:
        field.places() == [at(1, 1)]
    }

    def "a part keeps the places and the item fields it was built with when the source lists change afterwards"() {
        given:
        def places = [at(1, 1)]
        def fields = [new PlacedField.Text('details', [at(2, 1)])]
        def part = new PlacedFieldBuilder().name('batch').places(places).fields(fields).build()

        when:
        places << at(3, 1)
        fields << new PlacedField.Text('amount', [at(4, 1)])

        then:
        verifyAll {
            part.places() == [at(1, 1)]
            part.fields() == [new PlacedField.Text('details', [at(2, 1)])]
        }
    }
}
