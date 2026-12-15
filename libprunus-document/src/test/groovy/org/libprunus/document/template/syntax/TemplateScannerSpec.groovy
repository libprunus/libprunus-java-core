package org.libprunus.document.template.syntax

import static org.libprunus.document.template.TemplateRefusal.EMPTY_NAME
import static org.libprunus.document.template.TemplateRefusal.INVALID_NAME_CHARACTER
import static org.libprunus.document.template.TemplateRefusal.NAME_TOO_LONG
import static org.libprunus.document.template.TemplateRefusal.UNCLOSED_MARKER
import static org.libprunus.document.template.fixture.NameLimit.LONGEST_NAME
import static org.libprunus.document.template.syntax.TemplateSegment.Kind.PART_END
import static org.libprunus.document.template.syntax.TemplateSegment.Kind.PART_START
import static org.libprunus.document.template.syntax.TemplateSegment.Kind.TEXT

import org.libprunus.document.template.TemplateContract.TemplateSyntax
import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.fixture.ControlCharacters
import org.libprunus.document.template.fixture.LiteralBuilder
import org.libprunus.document.template.fixture.MarkerBuilder
import spock.lang.Specification

class TemplateScannerSpec extends Specification {
    def "text without markers is one literal covering all of it, lone braces and backslashes included"() {
        when:
        def scan = TemplateScanner.scan(text)

        then:
        scan == new TemplateScan.Scanned([new LiteralBuilder().text(text).start(0).end(text.length()).build()])

        where:
        text << ['Summary', 'a { b } c {x} }}', 'a\\b\\', 'two\nlines']
    }

    def "an empty text scans to no marker and no literal text"() {
        when:
        def scan = TemplateScanner.scan('')

        then:
        verifyAll {
            scan instanceof TemplateScan.Scanned
            scan.segments.findAll { it instanceof TemplateSegment.Marker }.isEmpty()
            scan.segments.findAll { it instanceof TemplateSegment.Literal }*.text.join() == ''
        }
    }

    def "literal suffix syntax retains the marker kind, trimmed name and original offsets"() {
        when:
        def scan = TemplateScanner.scan(text, TemplateSyntax.LITERAL_SUFFIX)

        then:
        scan == new TemplateScan.Scanned([new MarkerBuilder().kind(kind).name(name).start(0).end(text.length()).build()])

        where:
        text               || kind       | name
        '{{group}}'        || TEXT       | 'group'
        '{{group[]}}'      || TEXT       | 'group[]'
        '{{#group}}'       || PART_START | 'group'
        '{{/group}}'       || PART_END   | 'group'
        '{{  group  }}'    || TEXT       | 'group'
        '{{order.total}}'  || TEXT       | 'order.total'
        '{{first name}}'   || TEXT       | 'first name'
        '{{Größe}}'        || TEXT       | 'Größe'
        '{{a#b}}'          || TEXT       | 'a#b'
        '{{a/b}}'          || TEXT       | 'a/b'
        '{{a[]b}}'         || TEXT       | 'a[]b'
        '{{#group[]}}'     || PART_START | 'group[]'
        '{{/group[]}}'     || PART_END   | 'group[]'
        '{{ # group }}'    || PART_START | 'group'
        '{{#  group  }}'   || PART_START | 'group'
        '{{ / group }}'    || PART_END   | 'group'
        '{{ group [] }}'   || TEXT       | 'group []'
        '{{[]}}'           || TEXT       | '[]'
        '{{group []}}'     || TEXT       | 'group []'
    }

    def "markers and the literal text between them come out in order with offsets into the scanned text"() {
        when:
        def scan = TemplateScanner.scan('List {{group}} now')

        then:
        scan == new TemplateScan.Scanned([
                new LiteralBuilder().text('List ').start(0).end(5).build(),
                new MarkerBuilder().kind(TEXT).name('group').start(5).end(14).build(),
                new LiteralBuilder().text(' now').start(14).end(18).build()])
    }

    def "adjacent markers are two markers with no literal text between them"() {
        when:
        def scan = TemplateScanner.scan('{{label}}{{code}}')

        then:
        verifyAll {
            scan instanceof TemplateScan.Scanned
            scan.segments.findAll { it instanceof TemplateSegment.Marker } == [
                    new MarkerBuilder().kind(TEXT).name('label').start(0).end(9).build(),
                    new MarkerBuilder().kind(TEXT).name('code').start(9).end(17).build()]
            scan.segments.findAll { it instanceof TemplateSegment.Literal }*.text.join() == ''
        }
    }

    def "closing and opening part markers are scanned as markers without any structural check"() {
        when:
        def scan = TemplateScanner.scan('{{/batch}}{{#batch}}{{#row}}')

        then:
        scan == new TemplateScan.Scanned([
                new MarkerBuilder().kind(PART_END).name('batch').start(0).end(10).build(),
                new MarkerBuilder().kind(PART_START).name('batch').start(10).end(20).build(),
                new MarkerBuilder().kind(PART_START).name('row').start(20).end(28).build()])
    }

    def "an escaped opening is literal text with the escape resolved, so the would-be marker is no marker"() {
        when:
        def scan = TemplateScanner.scan('\\{{x}}')

        then:
        verifyAll {
            scan instanceof TemplateScan.Scanned
            scan.segments.findAll { it instanceof TemplateSegment.Marker }.isEmpty()
            scan.segments.findAll { it instanceof TemplateSegment.Literal }*.text.join() == '{{x}}'
            scan.segments.first().start() == 0
            scan.segments.last().end() == 6
            scan.escapes().intervals()*.start() == [0]
            scan.escapes().intervals()*.endExclusive() == [3]
        }
    }

    def "an escaped opening beside a real marker leaves exactly that marker, at its offsets in the source text"() {
        when:
        def scan = TemplateScanner.scan('a \\{{ {{code}}')

        then:
        verifyAll {
            scan instanceof TemplateScan.Scanned
            scan.segments.findAll { it instanceof TemplateSegment.Marker } ==
                    [new MarkerBuilder().kind(TEXT).name('code').start(6).end(14).build()]
            scan.segments.findAll { it instanceof TemplateSegment.Literal }*.text.join() == 'a {{ '
        }
    }

    def "a non-breaking space at the edge of a name is not trimmed and stays in the name"() {
        given:
        def space = String.valueOf((char) 0xA0)
        def text = '{{' + space + 'code' + space + '}}'

        when:
        def scan = TemplateScanner.scan(text)

        then:
        scan == new TemplateScan.Scanned([
                new MarkerBuilder().kind(TEXT).name(space + 'code' + space).start(0).end(text.length()).build()])
    }

    def "a backslash before a backslash is literal and the second one still escapes the opening braces"() {
        when:
        def scan = TemplateScanner.scan('\\\\{{x}}')

        then:
        verifyAll {
            scan instanceof TemplateScan.Scanned
            scan.segments.findAll { it instanceof TemplateSegment.Marker }.isEmpty()
            scan.segments.findAll { it instanceof TemplateSegment.Literal }*.text.join() == '\\{{x}}'
        }
    }

    def "an escaped opening of a part marker is literal text and no marker"() {
        when:
        def scan = TemplateScanner.scan('\\{{#batch}}')

        then:
        verifyAll {
            scan instanceof TemplateScan.Scanned
            scan.segments.findAll { it instanceof TemplateSegment.Marker }.isEmpty()
            scan.segments.findAll { it instanceof TemplateSegment.Literal }*.text.join() == '{{#batch}}'
        }
    }

    def "the first closing braces end a marker and what follows them is literal text"() {
        when:
        def scan = TemplateScanner.scan('{{label}}}}')

        then:
        scan == new TemplateScan.Scanned([
                new MarkerBuilder().kind(TEXT).name('label').start(0).end(9).build(),
                new LiteralBuilder().text('}}').start(9).end(11).build()])
    }

    def "a name that fills the length limit is accepted, without counting a prefix"() {
        given:
        def name = 'a' * LONGEST_NAME
        def filled = text.replace('NAME', name)

        when:
        def scan = TemplateScanner.scan(filled)

        then:
        scan == new TemplateScan.Scanned([
                new MarkerBuilder().kind(kind).name(name).start(0).end(filled.length()).build()])

        where:
        text         || kind
        '{{NAME}}'   || TEXT
        '{{#NAME}}'  || PART_START
        '{{/NAME}}'  || PART_END
    }

    def "a name past the length limit is refused at the opening of its marker"() {
        given:
        def text = 'x {{' + prefix + 'a' * (LONGEST_NAME + 1) + suffix + '}}'

        when:
        def scan = TemplateScanner.scan(text)

        then:
        scan == malformedAfterLiteral(NAME_TOO_LONG, text, 2)

        where:
        prefix | suffix
        ''     | ''
        '#'    | ''
        '/'    | ''
        ''     | '[]'
    }

    def "the length of a name is checked before its characters"() {
        given:
        def text = 'x {{' + name + '}}'

        when:
        def scan = TemplateScanner.scan(text)

        then:
        scan == malformedAfterLiteral(NAME_TOO_LONG, text, 2)

        where:
        name << ['a' * (LONGEST_NAME + 1) + '{', String.valueOf((char) 1) + 'a' * LONGEST_NAME]
    }

    def "an empty name is refused at the opening of its marker"() {
        when:
        def scan = TemplateScanner.scan(text)

        then:
        scan == malformedAfterLiteral(EMPTY_NAME, text, offset)

        where:
        text         || offset
        '{{}}'       || 0
        'ab {{  }}'  || 3
        '{{#}}'      || 0
        '{{/}}'      || 0
        '{{ # }}'    || 0
        'x {{ / }}'  || 2
    }

    def "a brace left inside a name is refused at the opening of its marker"() {
        when:
        def scan = TemplateScanner.scan(text)

        then:
        scan == malformedAfterLiteral(INVALID_NAME_CHARACTER, text, offset)

        where:
        text         || offset
        'ab {{a{b}}' || 3
        '{{a}b}}'    || 0
        'x {{#a}b}}' || 2
    }

    def "a control character inside a name, DEL and the C1 range included, is refused at the opening of its marker"() {
        given:
        def text = 'x {{a' + String.valueOf((char) codePoint) + 'b}}'

        when:
        def scan = TemplateScanner.scan(text)

        then:
        scan == malformedAfterLiteral(INVALID_NAME_CHARACTER, text, 2)

        where:
        codePoint << ControlCharacters.CODE_POINTS
    }

    def "a control character at the edge of a name is not trimmed away and is refused"() {
        when:
        def scan = TemplateScanner.scan(text)

        then:
        scan == malformedAfterLiteral(INVALID_NAME_CHARACTER, text, 0)

        where:
        text << ['{{\tcode}}', '{{code\t}}', '{{code\n}}']
    }

    def "an opening with no closing is refused at its opening"() {
        when:
        def scan = TemplateScanner.scan(text)

        then:
        scan == malformedAfterLiteral(UNCLOSED_MARKER, text, offset)

        where:
        text         || offset
        '{{'         || 0
        'ab {{name'  || 3
        'a {{b} c'   || 2
    }

    def "with several lexical faults the first one in the text is reported, with the segments before it"() {
        when:
        def scan = TemplateScanner.scan('{{label}} {{}} {{code')

        then:
        scan == new TemplateScan.Malformed(EMPTY_NAME, 10, [
                new MarkerBuilder().kind(TEXT).name('label').start(0).end(9).build(),
                new LiteralBuilder().text(' ').start(9).end(10).build()])
    }

    def "a fault after earlier markers carries every segment before it, the literal before the faulty marker included"() {
        when:
        def scan = TemplateScanner.scan('Good {{group}} and {{b')

        then:
        scan == new TemplateScan.Malformed(UNCLOSED_MARKER, 19, [
                new LiteralBuilder().text('Good ').start(0).end(5).build(),
                new MarkerBuilder().kind(TEXT).name('group').start(5).end(14).build(),
                new LiteralBuilder().text(' and ').start(14).end(19).build()])
    }

    def "a fault after an escaped opening carries the literal with the escape resolved"() {
        when:
        def scan = TemplateScanner.scan('a \\{{ {{')

        then:
        verifyAll {
            scan instanceof TemplateScan.Malformed
            scan.reason == UNCLOSED_MARKER
            scan.offset == 6
            scan.escapes().intervals()*.start() == [2]
            scan.before.findAll { it instanceof TemplateSegment.Marker }.isEmpty()
            scan.before.findAll { it instanceof TemplateSegment.Literal }*.text.join() == 'a {{ '
        }
    }

    def "the opening probe skips the whole escaped interval before scanning for the next opening"() {
        expect:
        TemplateScanner.hasOpening(text) == present

        where:
        text          || present
        '\\{{{'       || false
        '\\{{{{'      || true
        '{{'          || true
        '}'           || false
    }

    private static TemplateScan.Malformed malformedAfterLiteral(TemplateRefusal reason, String text, int offset) {
        def before = offset == 0 ? [] : [new LiteralBuilder().text(text.substring(0, offset)).start(0).end(offset).build()]
        new TemplateScan.Malformed(reason, offset, before)
    }
}
