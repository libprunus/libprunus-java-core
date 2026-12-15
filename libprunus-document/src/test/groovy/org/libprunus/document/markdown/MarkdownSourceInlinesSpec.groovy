package org.libprunus.document.markdown

import static org.libprunus.document.markdown.fixture.MarkdownSourceFixtures.*

import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.node.Heading
import org.commonmark.node.HtmlInline
import org.commonmark.node.Paragraph
import org.libprunus.document.markdown.MarkdownSource.Insertion
import org.libprunus.document.markdown.MarkdownSource.Result.Misplaced
import org.libprunus.document.markdown.fixture.SectionLedger
import spock.lang.Specification

class MarkdownSourceInlinesSpec extends Specification {
    def 'refuses a multiline inline HTML comment in a #host before admitting any records'() {
        given:
        def template = parse(source)
        int start = source.indexOf('slot')
        def at = locations(template, [slot(3, start, start + 'slot'.length())]).getFirst()
        def parent = MarkdownInsertions.node(at).parent
        assert parent.class == hostType
        String comment = '<!-- first\nsecond -->'
        // The indented continuation after a reference keeps the comment inline without a text prefix.
        def value = parse("[unused]: /reference\n    ${comment}")
        def paragraph = value.root().lastChild
        assert paragraph instanceof Paragraph
        def inlines = children(paragraph)
        assert inlines*.class == [HtmlInline]
        assert inlines[0].literal == comment
        def cursor = new MarkdownInsertionCursor(template, [new Insertion.Markdown(at, value)])
        def ledger = new SectionLedger()
        def renderer = new MarkdownSourceInlines(new MarkdownPlanBuilder(ledger), cursor, MarkdownInlineContext.SINGLE_LINE)

        when:
        renderer.render(parent, MarkdownOccurrence.template(template))

        then:
        def refusal = thrown(MarkdownPlanBuilder.Refused)
        verifyAll {
            refusal.result == new Misplaced(3, 0)
            ledger.admitted.isEmpty()
        }

        where:
        host         | source                         | hostType
        'heading'    | '# slot'                       | Heading
        'table cell' | '| slot | b |\n| --- | --- |'  | TableCell
    }
}
