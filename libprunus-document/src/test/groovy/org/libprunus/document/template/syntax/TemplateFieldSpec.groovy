package org.libprunus.document.template.syntax

import spock.lang.Specification

class TemplateFieldSpec extends Specification {

    def "a part whose fields are text fields is accepted and keeps them in order"() {
        when:
        def part = new TemplateField.Part('batch', [new TemplateField.Text('tags'), new TemplateField.Text('details')])

        then:
        part.fields() == [new TemplateField.Text('tags'), new TemplateField.Text('details')]
    }

    def "the fields of a part are not changed by later changes to the caller's list"() {
        given:
        def fields = [new TemplateField.Text('details')]
        def part = new TemplateField.Part('batch', fields)

        when:
        fields.add(new TemplateField.Text('amount'))

        then:
        part.fields() == [new TemplateField.Text('details')]
    }
}
