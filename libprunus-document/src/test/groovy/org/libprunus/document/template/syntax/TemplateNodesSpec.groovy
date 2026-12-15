package org.libprunus.document.template.syntax

import spock.lang.Specification

class TemplateNodesSpec extends Specification {

    def "of builds literal, field and repeat nodes in order, with a part body in its own repeat"() {
        when:
        def nodes = TemplateNodes.of(template, TemplateScanner.scan(template).segments)

        then:
        nodes == expected

        where:
        template                         || expected
        ''                               || []
        'a{{group}}b'                    || [literal('a'), field('group', 1), literal('b')]
        'a\n{{group}}\nb'                || [literal('a\n'), field('group', 2), literal('\nb')]
        'a{{#batch}}{{details}}{{/batch}}b' || [literal('a'), repeat('batch', 1, [field('details', 11)]), literal('b')]
        '{{#batch}}x{{/batch}}{{#batch}}y{{/batch}}' || [repeat('batch', 0, [literal('x')]), repeat('batch', 21, [literal('y')])]
    }

    def "of drops a line that holds only a part marker, indentation and line break included, and keeps a marker that shares its line"() {
        when:
        def nodes = TemplateNodes.of(template, TemplateScanner.scan(template).segments)

        then:
        nodes == expected

        where:
        template                                   || expected
        'a\n  {{#batch}}\n{{details}}\n {{/batch}}\nb' || [literal('a\n'), repeat('batch', 4, [field('details', 15), literal('\n')]), literal('b')]
        '{{#batch}}\n{{/batch}}'                   || [repeat('batch', 0, [])]
        'a\n{{#batch}} x\n{{/batch}}\nb'           || [literal('a\n'), repeat('batch', 2, [literal(' x\n')]), literal('b')]
        'a {{#batch}}\n{{/batch}}\nb'              || [literal('a '), repeat('batch', 2, [literal('\n')]), literal('b')]
        'a\n{{#batch}}\n{{/batch}} x'              || [literal('a\n'), repeat('batch', 2, []), literal(' x')]
        'a\n{{#batch}}\n{{details}}{{/batch}}\nb'  || [literal('a\n'), repeat('batch', 2, [field('details', 13)]), literal('\nb')]
    }

    private static TemplateNode literal(String text) {
        new TemplateNode.Literal(text)
    }

    private static TemplateNode field(String name, int offset) {
        new TemplateNode.Field(name, offset)
    }

    private static TemplateNode repeat(String name, int offset, List<TemplateNode> body) {
        new TemplateNode.Repeat(name, offset, body)
    }
}
