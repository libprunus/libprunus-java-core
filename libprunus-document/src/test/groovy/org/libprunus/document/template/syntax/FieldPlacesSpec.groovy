package org.libprunus.document.template.syntax

import static org.libprunus.document.template.fixture.Positions.at
import static org.libprunus.document.template.syntax.TemplateSegment.Kind.PART_END
import static org.libprunus.document.template.syntax.TemplateSegment.Kind.PART_START
import static org.libprunus.document.template.syntax.TemplateSegment.Kind.TEXT

import org.libprunus.document.template.PlacedField
import org.libprunus.document.template.TemplatePosition
import org.libprunus.document.template.fixture.MarkerBuilder
import org.libprunus.document.template.fixture.PlacedFieldBuilder
import spock.lang.Specification

class FieldPlacesSpec extends Specification {
    private final FieldPlaces<TemplatePosition> places = new FieldPlaces<>()

    def "place gives a top-level text field the place of its marker"() {
        given:
        places.add(marker(TEXT, 'code'), at(2, 5))

        when:
        def placed = places.place([new TemplateField.Text('code')])

        then:
        placed == [new PlacedField.Text('code', [at(2, 5)])]
    }

    def "place keeps every occurrence of a field in the order the markers were added, an identical place included twice"() {
        given:
        places.add(marker(TEXT, 'code'), at(1, 1))
        places.add(marker(TEXT, 'code'), at(3, 2))
        places.add(marker(TEXT, 'code'), at(3, 2))

        when:
        def placed = places.place([new TemplateField.Text('code')])

        then:
        placed == [new PlacedField.Text('code', [at(1, 1), at(3, 2), at(3, 2)])]
    }

    def "place gives a part the places of its start markers only and never one of its end markers"() {
        given:
        places.add(marker(PART_START, 'batch'), at(1, 1))
        places.add(marker(TEXT, 'details'), at(2, 1))
        places.add(marker(PART_END, 'batch'), at(3, 1))

        when:
        def placed = places.place([new TemplateField.Part('batch', [new TemplateField.Text('details')])])

        then:
        placed == [new PlacedFieldBuilder()
                .name('batch')
                .places([at(1, 1)])
                .fields([new PlacedField.Text('details', [at(2, 1)])])
                .build()]
    }

    def "place gives an empty part its start marker place and no item fields"() {
        given:
        places.add(marker(PART_START, 'batch'), at(1, 1))
        places.add(marker(PART_END, 'batch'), at(1, 11))

        when:
        def placed = places.place([new TemplateField.Part('batch', [])])

        then:
        placed == [new PlacedFieldBuilder().name('batch').places([at(1, 1)]).build()]
    }

    def "place keeps an item field apart from a top-level field of the same name"() {
        given:
        places.add(marker(TEXT, 'name'), at(1, 1))
        places.add(marker(PART_START, 'batch'), at(2, 1))
        places.add(marker(TEXT, 'name'), at(3, 1))
        places.add(marker(PART_END, 'batch'), at(4, 1))

        when:
        def placed = places.place([
                new TemplateField.Text('name'),
                new TemplateField.Part('batch', [new TemplateField.Text('name')])])

        then:
        placed == [
                new PlacedField.Text('name', [at(1, 1)]),
                new PlacedFieldBuilder()
                        .name('batch')
                        .places([at(2, 1)])
                        .fields([new PlacedField.Text('name', [at(3, 1)])])
                        .build()]
    }

    def "place gives a marker added after a part end back to the top level"() {
        given:
        places.add(marker(PART_START, 'batch'), at(1, 1))
        places.add(marker(TEXT, 'name'), at(2, 1))
        places.add(marker(PART_END, 'batch'), at(3, 1))
        places.add(marker(TEXT, 'name'), at(4, 1))

        when:
        def placed = places.place([
                new TemplateField.Part('batch', [new TemplateField.Text('name')]),
                new TemplateField.Text('name')])

        then:
        placed == [
                new PlacedFieldBuilder()
                        .name('batch')
                        .places([at(1, 1)])
                        .fields([new PlacedField.Text('name', [at(2, 1)])])
                        .build(),
                new PlacedField.Text('name', [at(4, 1)])]
    }

    def "place merges the item places of a part used twice, each item field in its own order of appearance"() {
        given:
        places.add(marker(PART_START, 'batch'), at(1, 1))
        places.add(marker(TEXT, 'details'), at(2, 1))
        places.add(marker(PART_END, 'batch'), at(3, 1))
        places.add(marker(PART_START, 'batch'), at(4, 1))
        places.add(marker(TEXT, 'amount'), at(5, 1))
        places.add(marker(TEXT, 'details'), at(5, 12))
        places.add(marker(PART_END, 'batch'), at(6, 1))

        when:
        def placed = places.place([
                new TemplateField.Part('batch', [new TemplateField.Text('details'), new TemplateField.Text('amount')])])

        then:
        placed == [new PlacedFieldBuilder()
                .name('batch')
                .places([at(1, 1), at(4, 1)])
                .fields([
                        new PlacedField.Text('details', [at(2, 1), at(5, 12)]),
                        new PlacedField.Text('amount', [at(5, 1)])])
                .build()]
    }

    def "place follows the order of the declared fields and not the order the markers were added"() {
        given:
        places.add(marker(TEXT, 'second'), at(1, 1))
        places.add(marker(PART_START, 'batch'), at(2, 1))
        places.add(marker(TEXT, 'details'), at(3, 1))
        places.add(marker(PART_END, 'batch'), at(4, 1))
        places.add(marker(TEXT, 'first'), at(5, 1))

        when:
        def placed = places.place([
                new TemplateField.Text('first'),
                new TemplateField.Part('batch', [new TemplateField.Text('details')]),
                new TemplateField.Text('second')])

        then:
        placed*.name() == ['first', 'batch', 'second']
        placed*.places() == [[at(5, 1)], [at(2, 1)], [at(1, 1)]]
    }

    private static TemplateSegment.Marker marker(TemplateSegment.Kind kind, String name) {
        new MarkerBuilder().kind(kind).name(name).build()
    }
}
