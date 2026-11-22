package org.libprunus.document.template

import spock.lang.Specification

class TemplateNodesSpec extends Specification {

    def "of builds literal, field and repeat nodes in order, with a part body in its own repeat"() {
        when:
        def nodes = TemplateNodes.of(template, TemplateSyntax.scan(template).segments)

        then:
        nodes == expected

        where:
        template                         || expected
        ''                               || []
        'a{{group}}b'                    || [literal('a'), field('group'), literal('b')]
        'a\n{{group}}\nb'                || [literal('a\n'), field('group'), literal('\nb')]
        'a{{#batch}}{{details}}{{/batch}}b' || [literal('a'), repeat('batch', [field('details')]), literal('b')]
        '{{#batch}}x{{/batch}}{{#batch}}y{{/batch}}' || [repeat('batch', [literal('x')]), repeat('batch', [literal('y')])]
    }

    def "of drops a line that holds only a part marker, indentation and line break included, and keeps a marker that shares its line"() {
        when:
        def nodes = TemplateNodes.of(template, TemplateSyntax.scan(template).segments)

        then:
        nodes == expected

        where:
        template                                   || expected
        'a\n  {{#batch}}\n{{details}}\n {{/batch}}\nb' || [literal('a\n'), repeat('batch', [field('details'), literal('\n')]), literal('b')]
        '{{#batch}}\n{{/batch}}'                   || [repeat('batch', [])]
        'a\n{{#batch}} x\n{{/batch}}\nb'           || [literal('a\n'), repeat('batch', [literal(' x\n')]), literal('b')]
        'a {{#batch}}\n{{/batch}}\nb'              || [literal('a '), repeat('batch', [literal('\n')]), literal('b')]
        'a\n{{#batch}}\n{{/batch}} x'              || [literal('a\n'), repeat('batch', []), literal(' x')]
        'a\n{{#batch}}\n{{details}}{{/batch}}\nb'  || [literal('a\n'), repeat('batch', [field('details')]), literal('\nb')]
    }

    private static TemplateNode literal(String text) {
        new TemplateNode.Literal(text)
    }

    private static TemplateNode field(String name) {
        new TemplateNode.Field(name)
    }

    private static TemplateNode repeat(String name, List<TemplateNode> body) {
        new TemplateNode.Repeat(name, body)
    }
}
