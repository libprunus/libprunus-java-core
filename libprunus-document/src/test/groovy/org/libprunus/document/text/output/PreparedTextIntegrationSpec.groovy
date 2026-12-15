package org.libprunus.document.text.output

import static org.libprunus.document.text.output.ReportText.*

import org.commonmark.node.Link
import org.commonmark.node.OrderedList
import org.commonmark.parser.Parser
import org.libprunus.document.markdown.MarkdownBudget
import org.libprunus.document.markdown.MarkdownProjection
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import org.libprunus.document.rendering.RenderKind
import org.libprunus.document.template.TemplatePosition
import org.libprunus.document.template.mapping.*
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.text.preparation.TextPreparationAllowance
import org.libprunus.document.text.report.ReportMarkdownRefusal
import spock.lang.Specification

class PreparedTextIntegrationSpec extends Specification {
    private static final ValuePosition ITEMS = ValuePosition.ROOT.member('items')
    private static final ValuePosition VALUE = ITEMS.index(1)

    def 'field preparation freezes labels, visible text and the original distinct uses before appending to a plain member'() {
        given:
        def fields = [new TextTemplates.ReportField.RepeatCount(ITEMS),
                      new TextTemplates.ReportField.Hidden('First'),
                      new TextTemplates.ReportField.Visible('Next', VALUE, RenderKind.MARKDOWN, '**é**', Optional.empty()),
                      new TextTemplates.ReportField.Visible('Again', VALUE, RenderKind.TEXT, '', Optional.empty())]
        def member = LIMITS.newMemberBudget()
        def prepared = TextTemplates.prepareReportFields(4, fields, HIDDEN, LIMITS, { false }, ALLOWANCE, member).prepared()
        def section = prepared.takeReportSection(PreparedText.ReportFormat.PLAIN_TEXT, ALLOWANCE).section()
        def request = main('Body\r\n', TextOutputKind.PLAIN_TEXT).reportSections([new TextRequest.ReportSection(4, section)]).build()
        def expected = 'Body\r\n\n\nFirst: \n\nCannot view\n\nNext: \n\né\n\nAgain: '

        when:
        def finalText = TextTemplates.prepare(request, ALLOWANCE, member).prepared()

        then:
        verifyAll {
            prepared.emittedReportLabelOrdinals() == [1, 2, 3]
            section.consumption().uses() == [new ValueConsumption.Use(ITEMS, ValueUse.REPEAT_COUNT),
                                             new ValueConsumption.Use(VALUE, ValueUse.INSERTED)]
            finalText.consumption() == section.consumption()
            finalText.outputUtf8Bytes() == expected.getBytes('UTF-8').length
            finalText.fill() == new TextFill.Filled(expected)
        }
    }

    def 'a consumed layout refuses every second operation after producing its first result'() {
        given:
        def prepared = TextTemplates.prepare(layout(source, 3).build()).prepared()
        def first = consumeAsSection ? prepared.takeReportSection(PreparedText.ReportFormat.WORD, ALLOWANCE) : prepared.fill()

        when:
        if (consumeAsSection) prepared.fill()
        else prepared.takeReportSection(PreparedText.ReportFormat.WORD, ALLOWANCE)

        then:
        thrown(IllegalStateException)
        consumeAsSection ? (source.empty ? first instanceof PreparedText.ReportPreparation.Empty :
                first instanceof PreparedText.ReportPreparation.Ready) : first instanceof TextFill.Filled

        where:
        [source, consumeAsSection] << [['', 'Body'], [true, false]].combinations()
    }

    def 'conversion consumes a layout on cancellation and leaves no section available for a second attempt'() {
        given:
        def stop = new java.util.concurrent.atomic.AtomicBoolean()
        def prepared = TextTemplates.prepare(layout('**body**', 1).cancelled(stop::get).build()).prepared()
        stop.set(true)
        def refused = prepared.takeReportSection(PreparedText.ReportFormat.WORD, ALLOWANCE)

        when:
        stop.set(false)
        prepared.fill()

        then:
        thrown(IllegalStateException)
        refused == new PreparedText.ReportPreparation.Refused(new TextFill.Cancelled())
    }

    def 'literal preparation distinguishes an exact allowance from individual, batch and tied exhaustion'() {
        given:
        def request = main('A', TextOutputKind.PLAIN_TEXT).build()
        def member = TextPreparationAllowance.MemberBudget.create(LIMITS.markdownLimits(), memberUnits)
        def batch = TextPreparationAllowance.builder().planUnits(batchUnits).build()

        when:
        def result = TextTemplates.prepare(request, batch, member)

        then:
        if (expected == null) {
            verifyAll {
                result.prepared().fill() == new TextFill.Filled('A')
                member.remaining(TextPreparationAllowance.Counter.PLAN_UNITS) == 0
            }
        } else {
            verifyAll {
                result == expected
                member.remaining(TextPreparationAllowance.Counter.PLAN_UNITS) == memberUnits
            }
        }

        where:
        memberUnits | batchUnits || expected
        1           | 1          || null
        0           | 1          || new TextPreparation.Refused(new TextFill.Limited(TextLimit.EXPANSION))
        1           | 0          || new TextPreparation.Limited(TextPreparationAllowance.Counter.PLAN_UNITS)
        0           | 0          || new TextPreparation.Limited(TextPreparationAllowance.Counter.PLAN_UNITS)
    }

    def 'a prepared Word report section keeps the checked link destination and the exact Markdown source'() {
        given:
        def source = 'See [site](IRCS://example.org) and [label](javascript:discard).'
        def first = TextTemplates.prepare(layout(source, 6).build()).prepared()
        def expected = TextTemplates.prepare(layout(source, 6).build()).prepared().fill().text()

        when:
        def section = first.takeReportSection(PreparedText.ReportFormat.WORD, ALLOWANCE).section()

        then:
        def paragraph = Parser.builder().build().parse(section.source()).firstChild
        def children = []
        for (def node = paragraph.firstChild; node != null; node = node.next) children << node
        verifyAll {
            section.source() == expected
            section.markdownSourceCharacters() == expected.length()
            section.consumption().uses().empty
            children.findAll { it instanceof Link }*.destination == ['IRCS://example.org']
            !section.source().contains('javascript:')
        }
    }

    def 'detached independent lists retain their starts across both joins and charge the exact final bytes'() {
        given:
        def member = LIMITS.newMemberBudget()
        def sections = [[3, '7. middle'], [7, '9. final']].collect { ordinal, source ->
            def ready = TextTemplates.prepare(layout(source, ordinal).build(), ALLOWANCE, member).prepared()
            new TextRequest.ReportSection(ordinal, ready.takeReportSection(PreparedText.ReportFormat.MARKDOWN_SOURCE, ALLOWANCE).section())
        }
        def request = main('3. head 😀', TextOutputKind.MARKDOWN_SOURCE).reportSections(sections).build()

        when:
        def prepared = TextTemplates.prepare(request, ALLOWANCE, member).prepared()

        then:
        def text = prepared.fill().text()
        def root = Parser.builder().build().parse(text)
        def lists = []
        for (def node = root.firstChild; node != null; node = node.next) lists << node
        verifyAll {
            lists.size() == 3
            lists.every { it instanceof OrderedList }
            lists*.markerStartNumber == [3, 7, 9]
            prepared.outputUtf8Bytes() == text.getBytes('UTF-8').length
        }
    }

    def 'batch retention and the node limit of the second parse return their distinct causes and original position'() {
        given:
        def limits = TextLimits.builder().markdownLimits(MarkdownLimits.builder().maximumNodes(3).build()).build()
        def fields = [new TextTemplates.ReportField.Visible('A', ITEMS.index(0), RenderKind.MARKDOWN, 'ok', Optional.empty()),
                      new TextTemplates.ReportField.Visible('B', VALUE, RenderKind.MARKDOWN, '**bold**', Optional.empty())]
        def allowance = TextPreparationAllowance.builder().markdownSourceCharacters(remaining).build()

        when:
        def result = TextTemplates.prepareReportFields(8, fields, HIDDEN, limits, { false }, allowance, limits.newMemberBudget())

        then:
        result == expected

        where:
        remaining      || expected
        7              || new TextPreparation.Limited(TextPreparationAllowance.Counter.MARKDOWN_SOURCE_CHARACTERS)
        Long.MAX_VALUE || new TextPreparation.ReportRefused(new ReportMarkdownRefusal(MarkdownRefusal.NODE_LIMIT, 8, Optional.of(VALUE)))
    }

    def 'report placement carries the detected offset in the original field after prior labels and CRLF'() {
        given:
        def fields = [new TextTemplates.ReportField.Visible('First', ITEMS.index(0), RenderKind.TEXT, '', Optional.empty()),
                      new TextTemplates.ReportField.Visible('Next', VALUE, RenderKind.TEXT, '前\r\n𠮷https://example.invalid', Optional.empty())]

        when:
        def result = TextTemplates.prepareReportFields(17, fields, HIDDEN, LIMITS, { false }, ALLOWANCE, LIMITS.newMemberBudget())

        then:
        result == new TextPreparation.Refused(new TextFill.Misplaced(TextPlacementRefusal.MARKDOWN_POSITION,
                new TextPlacement.ReportSection(17, new TemplatePosition(6, 3)), Optional.of(VALUE)))
    }

    def 'projection reads the exact delivered Markdown and discards all links on record or address overflow'() {
        given:
        def body = TextTemplates.prepare(layout('😀 [one](/a) [two](/b)', 0).build()).prepared().fill().text()
        def budget = MarkdownBudget.create(MarkdownLimits.builder().build(), { false })

        when:
        def projection = MarkdownProjection.project(new MarkdownProjection.Request(body, budget, records, bytes))

        then:
        if (fits) {
            def links = projection.links()
            verifyAll {
                links.size() == 2
                links*.address() == ['/a', '/b']
                links.collect { link ->
                    body.substring(body.offsetByCodePoints(0, link.start()), body.offsetByCodePoints(0, link.end()))
                } == ['[one](</a>)', '[two](</b>)']
            }
        } else {
            projection instanceof MarkdownProjection.Result.Limited
        }

        where:
        records | bytes || fits
        2       | 4     || true
        1       | 4     || false
        2       | 3     || false
    }
}
