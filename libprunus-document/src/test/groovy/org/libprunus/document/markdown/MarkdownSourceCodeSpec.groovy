package org.libprunus.document.markdown

import static org.libprunus.document.markdown.fixture.MarkdownSourceFixtures.*

import org.commonmark.node.IndentedCodeBlock
import org.libprunus.document.markdown.MarkdownSource.Insertion
import org.libprunus.document.markdown.MarkdownSource.Result.Misplaced
import org.libprunus.document.markdown.MarkdownSource.Result.Ready
import org.libprunus.document.markdown.fixture.SectionLedger
import spock.lang.Specification

class MarkdownSourceCodeSpec extends Specification {
    def 'literal substitutions reread within one code node with the original surrounding text'() {
        given:
        def template = parse(source)
        int start = source.indexOf('slot')
        def at = locations(template, [slot(0, start, start + 'slot'.length())]).first()

        when:
        def result = MarkdownSource.plan(template, [new Insertion.Text(at, value)], new SectionLedger())

        then:
        result instanceof Ready
        String rendered = fragments(result).join()
        verifyAll {
            shapeOf(rendered) == expected
            rendered.startsWith(leading)
            rendered.endsWith(trailing)
        }

        where:
        source                     | value          || leading    | trailing | expected
        '`slot`'                   | '`edge'        || '`` '      | ' ``'    | ['Paragraph', 'Code:`edge']
        '`slot`'                   | 'edge`'        || '`` '      | ' ``'    | ['Paragraph', 'Code:edge`']
        '`slot`'                   | '   '          || '`'        | '`'      | ['Paragraph', 'Code:   ']
        '`slot tail`'              | ''             || '`'        | '`'      | ['Paragraph', 'Code: tail']
        '~~~ type`tag\nslot\n~~~'  | '~~~~\n# text' || '~~~~~ '   | '~~~~~'  | ['FencedCodeBlock:~~~~\n# text\n']
    }

    def 'an indented code substitution retains its block and line boundaries'() {
        given:
        def template = parse('    slot\n    tail')
        def at = locations(template, [slot(0, 4, 8)]).first()

        when:
        def result = MarkdownSource.plan(template, [new Insertion.Text(at, '# sample\n- item')], new SectionLedger())

        then:
        result instanceof Ready
        def blocks = children(parse(fragments(result).join()).root())
        verifyAll {
            blocks*.class == [IndentedCodeBlock]
            blocks*.literal == ['# sample\n- item\ntail\n']
        }
    }

    def 'two substitutions share one fenced literal without shifting the second original source range'() {
        given:
        def source = '~~~\nfirst slot\nlast slot\n~~~'
        def template = parse(source)
        int first = source.indexOf('slot')
        int last = source.lastIndexOf('slot')
        def positions = locations(template, [slot(0, first, first + 4), slot(1, last, last + 4)])
        def replacements = [new Insertion.Text(positions.first(), 'expanded\nnew line'),
            new Insertion.Text(positions.last(), 'short')]

        when:
        def result = MarkdownSource.plan(template, replacements, new SectionLedger())

        then:
        result instanceof Ready
        shapeOf(fragments(result).join()) == ['FencedCodeBlock:first expanded\nnew line\nlast short\n']
    }

    def 'a blank fenced body stays a separate empty block when generating source'() {
        given:
        def template = parse('```\n```\n\nAfter')

        when:
        def result = MarkdownSource.plan(template, [], new SectionLedger())

        then:
        result instanceof Ready
        shapeOf(fragments(result).join()) == ['FencedCodeBlock:', 'Paragraph', 'After']
    }

    def 'a code placement refuses a fragment that cannot be preserved as a literal'() {
        given:
        def template = parse('`slot`\n\nslot')
        def positions = locations(template, [slot(4, 1, 5), slot(5, 8, 12)])
        def first = markdown ? new Insertion.Markdown(positions[0], parse(value)) : new Insertion.Text(positions[0], value)
        def ledger = new SectionLedger()

        when:
        def result = MarkdownSource.plan(template, [first, new Insertion.Text(positions[1], 'later')], ledger)

        then:
        verifyAll {
            result == new Misplaced(4, 0)
            ledger.admitted*.last().sum(0L) == 0L
        }

        where:
        markdown | value
        true     | '**label**'
        false    | 'a\rb'
        false    | ''
    }
}
