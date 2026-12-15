package org.libprunus.document.template.syntax

import static org.libprunus.document.template.TemplateRefusal.CONFLICTING_FIELD
import static org.libprunus.document.template.TemplateRefusal.MISMATCHED_PART_END
import static org.libprunus.document.template.TemplateRefusal.NESTED_PART
import static org.libprunus.document.template.TemplateRefusal.UNCLOSED_PART
import static org.libprunus.document.template.TemplateRefusal.UNEXPECTED_PART_END
import static org.libprunus.document.template.fixture.RefusedMarkers.inOpenPart
import static org.libprunus.document.template.fixture.RefusedMarkers.named

import org.libprunus.document.template.RefusedMarker
import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.fixture.MarkerBuilder
import spock.lang.Specification

class TemplateDeclarationSpec extends Specification {

    def "a declaration with nothing added has no fields and finishes cleanly"() {
        given:
        def declaration = newDeclaration()

        when:
        def refusal = declaration.finish()

        then:
        verifyAll {
            declaration.fields().isEmpty()
            refusal.isEmpty()
        }
    }

    def "text fields are declared in order of first occurrence and a repeated name stays one field"() {
        given:
        def declaration = newDeclaration()
        def markers = ['TEXT:label', 'TEXT:code', 'TEXT:label', 'TEXT:spare', 'TEXT:code']

        when:
        def refusals = addAll(declaration, markers)

        then:
        verifyAll {
            refusals.size() == markers.size()
            refusals.every { it.isEmpty() }
            declaration.fields() == [
                    new TemplateField.Text('label'),
                    new TemplateField.Text('code'),
                    new TemplateField.Text('spare')]
            declaration.finish().isEmpty()
        }
    }

    def "a part collects the text fields used inside it, in order, and closes cleanly"() {
        given:
        def declaration = newDeclaration()
        def markers = ['TEXT:label', 'PART_START:batch', 'TEXT:details', 'TEXT:amount', 'TEXT:details',
                       'PART_END:batch', 'TEXT:code']

        when:
        def refusals = addAll(declaration, markers)

        then:
        verifyAll {
            refusals.size() == markers.size()
            refusals.every { it.isEmpty() }
            declaration.fields() == [
                    new TemplateField.Text('label'),
                    new TemplateField.Part('batch', [new TemplateField.Text('details'), new TemplateField.Text('amount')]),
                    new TemplateField.Text('code')]
            declaration.finish().isEmpty()
        }
    }

    def "a part with nothing inside is declared with no item fields"() {
        given:
        def declaration = newDeclaration()
        def markers = ['PART_START:batch', 'PART_END:batch']

        when:
        def refusals = addAll(declaration, markers)

        then:
        verifyAll {
            refusals.size() == markers.size()
            refusals.every { it.isEmpty() }
            declaration.fields() == [new TemplateField.Part('batch', [])]
        }
    }

    def "a part used twice with the same item fields is one field"() {
        given:
        def declaration = newDeclaration()
        def markers = ['PART_START:batch', 'TEXT:details', 'PART_END:batch',
                       'PART_START:batch', 'TEXT:details', 'PART_END:batch']

        when:
        def refusals = addAll(declaration, markers)

        then:
        verifyAll {
            refusals.size() == markers.size()
            refusals.every { it.isEmpty() }
            declaration.fields() == [new TemplateField.Part('batch', [new TemplateField.Text('details')])]
        }
    }

    def "a part used twice is one part whose item fields are the union in order of first occurrence"() {
        given:
        def declaration = newDeclaration()
        def markers = ['PART_START:batch', 'TEXT:details', 'PART_END:batch',
                       'PART_START:batch', 'TEXT:amount', 'TEXT:details', 'PART_END:batch']

        when:
        def refusals = addAll(declaration, markers)

        then:
        verifyAll {
            refusals.size() == markers.size()
            refusals.every { it.isEmpty() }
            declaration.fields() == [
                    new TemplateField.Part('batch', [new TemplateField.Text('details'), new TemplateField.Text('amount')])]
        }
    }

    def "the item fields of a part are a namespace apart from the top level"() {
        given:
        def declaration = newDeclaration()
        def markers = ['TEXT:name', 'PART_START:batch', 'TEXT:name', 'PART_END:batch']

        when:
        def refusals = addAll(declaration, markers)

        then:
        verifyAll {
            refusals.size() == markers.size()
            refusals.every { it.isEmpty() }
            declaration.fields() == [
                    new TemplateField.Text('name'),
                    new TemplateField.Part('batch', [new TemplateField.Text('name')])]
        }
    }

    def "a part and an item field of the same name are separate fields"() {
        given:
        def declaration = newDeclaration()
        def markers = ['PART_START:batch', 'TEXT:batch', 'PART_END:batch']

        when:
        def refusals = addAll(declaration, markers)

        then:
        verifyAll {
            refusals.size() == markers.size()
            refusals.every { it.isEmpty() }
            declaration.fields() == [new TemplateField.Part('batch', [new TemplateField.Text('batch')])]
        }
    }

    def "each marker is refused or accepted as its position in the sequence says, and a refused one changes nothing"() {
        given:
        def declaration = newDeclaration()

        when:
        def refusals = addAll(declaration, markers)

        then:
        verifyAll {
            expected.size() == markers.size()
            refusals.size() == markers.size()
            refusals*.orElse(null) == expected
        }

        where:
        markers                                                                      || expected
        ['PART_START:batch', 'PART_START:row']                                       || [null, refused(NESTED_PART, inOpenPart('row', 'batch'))]
        ['PART_START:batch', 'TEXT:a', 'PART_START:row']                             || [null, null, refused(NESTED_PART, inOpenPart('row', 'batch'))]
        ['PART_START:batch', 'PART_START:row', 'PART_END:batch']                     || [null, refused(NESTED_PART, inOpenPart('row', 'batch')), null]
        ['PART_END:batch']                                                           || [refused(UNEXPECTED_PART_END, named('batch'))]
        ['PART_END:batch', 'PART_START:row']                                         || [refused(UNEXPECTED_PART_END, named('batch')), null]
        ['PART_START:batch', 'PART_END:batch', 'PART_END:batch']                     || [null, null, refused(UNEXPECTED_PART_END, named('batch'))]
        ['PART_START:batch', 'PART_END:row']                                         || [null, refused(MISMATCHED_PART_END, inOpenPart('row', 'batch'))]
        ['PART_START:batch', 'PART_END:row', 'PART_END:batch']                       || [null, refused(MISMATCHED_PART_END, inOpenPart('row', 'batch')), null]
        ['PART_START:group', 'PART_END:group', 'TEXT:group']                         || [null, null, refused(CONFLICTING_FIELD, named('group'))]
        ['TEXT:group', 'PART_START:group']                                           || [null, refused(CONFLICTING_FIELD, named('group'))]
        ['TEXT:a', 'PART_START:batch', 'PART_END:batch', 'TEXT:b', 'PART_START:a']   || [null, null, null, null, refused(CONFLICTING_FIELD, named('a'))]
    }

    def "a refused end marker leaves its part open"() {
        given:
        def declaration = newDeclaration()
        def markers = ['TEXT:label', 'PART_START:batch', 'PART_END:row']

        when:
        def refusals = addAll(declaration, markers)

        then:
        verifyAll {
            refusals.size() == markers.size()
            refusals*.orElse(null) == [null, null, refused(MISMATCHED_PART_END, inOpenPart('row', 'batch'))]
            declaration.finish() == Optional.of(refused(UNCLOSED_PART, named('batch')))
        }
    }

    def "a refused part start adds no field"() {
        given:
        def declaration = newDeclaration()
        def markers = ['TEXT:group', 'PART_START:group']

        when:
        def refusals = addAll(declaration, markers)

        then:
        verifyAll {
            refusals*.orElse(null) == [null, refused(CONFLICTING_FIELD, named('group'))]
            declaration.fields() == [new TemplateField.Text('group')]
        }
    }

    def "a part still open at the end is refused by finish and a closed part is not"() {
        given:
        def declaration = newDeclaration()
        def refusals = addAll(declaration, markers)

        when:
        def refusal = declaration.finish()

        then:
        verifyAll {
            refusals.size() == markers.size()
            refusals.every { it.isEmpty() }
            refusal == expected
        }

        where:
        markers                                           || expected
        ['PART_START:batch']                              || Optional.of(refused(UNCLOSED_PART, named('batch')))
        ['TEXT:a', 'PART_START:batch', 'TEXT:details']    || Optional.of(refused(UNCLOSED_PART, named('batch')))
        ['PART_START:batch', 'PART_END:batch']            || Optional.empty()
        ['TEXT:a']                                        || Optional.empty()
    }

    private static TemplateDeclaration.Refusal refused(TemplateRefusal reason, RefusedMarker marker) {
        new TemplateDeclaration.Refusal(reason, marker)
    }

    private static TemplateDeclaration newDeclaration() {
        TemplateDeclaration.create()
    }

    private static List<Optional<TemplateDeclaration.Refusal>> addAll(TemplateDeclaration declaration, List<String> markers) {
        markers.collect { declaration.add(parse(it)) }
    }

    private static TemplateSegment.Marker parse(String kindAndName) {
        def parts = kindAndName.split(':')
        new MarkerBuilder().kind(TemplateSegment.Kind.valueOf(parts[0])).name(parts[1]).build()
    }
}
