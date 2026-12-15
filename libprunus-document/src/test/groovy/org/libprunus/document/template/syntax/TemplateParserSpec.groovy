package org.libprunus.document.template.syntax

import static org.libprunus.document.template.fixture.RefusedMarkers.inOpenPart
import static org.libprunus.document.template.fixture.RefusedMarkers.named

import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.fixture.TextRefusalBuilder
import spock.lang.Specification

class TemplateParserSpec extends Specification {

    def "parse of a template that declares cleanly keeps its segments and declares its fields"() {
        when:
        def parsed = TemplateParser.parse('Listed {{group}}')

        then:
        parsed == new TemplateParser.Parsed.Declared(
                [new TemplateField.Text('group')],
                [new TemplateSegment.Literal('Listed ', 0, 7), new TemplateSegment.Marker(TemplateSegment.Kind.TEXT, 'group', 7, 16)])
    }

    def "parse refuses a lexical fault with the position of the fault and an unnamed marker"() {
        when:
        def parsed = TemplateParser.parse('a\n{{}}')

        then:
        parsed == new TemplateParser.Parsed.Refused(
                new TextRefusalBuilder().reason(TemplateRefusal.EMPTY_NAME).line(2).inspection())
    }

    def "parse refuses an unclosed part at its start marker naming the open part"() {
        when:
        def parsed = TemplateParser.parse('a\n  {{# batch }}\nb')

        then:
        parsed == new TemplateParser.Parsed.Refused(new TextRefusalBuilder()
                .reason(TemplateRefusal.UNCLOSED_PART).marker(named('batch')).line(2).column(3).inspection())
    }

    def "parse refuses a malformed marker after the markers before it declared cleanly"() {
        when:
        def parsed = TemplateParser.parse('{{ok}}\nx {{bad')

        then:
        parsed == new TemplateParser.Parsed.Refused(
                new TextRefusalBuilder().reason(TemplateRefusal.UNCLOSED_MARKER).line(2).column(3).inspection())
    }

    def "parse refuses a structural fault at its marker with the names the declaration gives"() {
        when:
        def parsed = TemplateParser.parse(template)

        then:
        parsed == new TemplateParser.Parsed.Refused(
                new TextRefusalBuilder().reason(reason).marker(marker).line(2).column(1).inspection())

        where:
        template                        || reason                             | marker
        'a\n{{/ batch }}'               || TemplateRefusal.UNEXPECTED_PART_END | named('batch')
        '{{#batch}}\n{{/ row }}'        || TemplateRefusal.MISMATCHED_PART_END | inOpenPart('row', 'batch')
        '{{#batch}}\n{{# row }}'        || TemplateRefusal.NESTED_PART         | inOpenPart('row', 'batch')
        '{{group}}\n{{# group }}'       || TemplateRefusal.CONFLICTING_FIELD   | named('group')
    }
}
