package org.libprunus.document.template.syntax

import spock.lang.Specification

class TemplateLinesSpec extends Specification {

    def "breakLength counts a newline, a carriage return and a carriage return plus newline as one break each"() {
        expect:
        TemplateLines.breakLength(text, 1) == length

        where:
        text      || length
        'a\nb'    || 1
        'a\rb'    || 1
        'a\r\nb'  || 2
        'a\n\rb'  || 1
        'a\r'     || 1
        'abc'     || 0
    }

    def "indentationBefore counts the spaces and tabs between the line start and the marker, or refuses a marker that follows text"() {
        expect:
        TemplateLines.indentationBefore(text, text.lastIndexOf('{{')) == indentation

        where:
        text                || indentation
        '{{#a}}'            || 0
        ' \t{{#a}}'         || 2
        'x\n  {{#a}}'       || 2
        'x\r\n {{#a}}'      || 1
        'x {{#a}}'          || -1
        '{{b}}{{#a}}'       || -1
    }

    def "trailingBreakAfter counts the spaces, tabs and one break after the marker, or refuses a marker followed by text"() {
        expect:
        TemplateLines.trailingBreakAfter(text, text.indexOf('}}') + 2) == trailing

        where:
        text                || trailing
        '{{#a}}'            || 0
        '{{#a}} \t'         || 2
        '{{#a}}\nx'         || 1
        '{{#a}} \r\nx'      || 3
        '{{#a}}\rx'         || 1
        '{{#a}} x'          || -1
    }
}
