package org.libprunus.document.text.output

import static org.libprunus.document.text.output.ReportText.*

import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import org.libprunus.document.rendering.RenderIntent
import org.libprunus.document.rendering.ScalarKind
import org.libprunus.document.template.PlacedField
import org.libprunus.document.template.TemplatePosition
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.mapping.PositionFact
import org.libprunus.document.template.mapping.PositionIntent
import org.libprunus.document.template.mapping.ValueConsumption
import org.libprunus.document.template.mapping.ValueTree
import org.libprunus.document.template.mapping.ValueUse
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.text.preparation.TextPreparationAllowance
import org.libprunus.document.text.report.ReportMarkdownRefusal
import org.libprunus.json.JsonMember
import org.libprunus.json.JsonNull
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonString
import spock.lang.Specification

class TextMarkdownValuesIntegrationSpec extends Specification {
    private static final ValuePosition CAPTION = ValuePosition.ROOT.member('caption')
    private static final ValuePosition DETAIL = ValuePosition.ROOT.member('detail')
    private static final ValuePosition HIDDEN_VALUE = ValuePosition.ROOT.member('hidden')
    private static final String BODY = '\uFEFF{{caption}} {{caption}}\n\n{{detail}}\n\n{{hidden}}'
    private static final int SECTION = 7
    private static final String VALUE = 'first **heading**'

    def 'Markdown inspection preserves the declared member shapes or names the original impossible placement'() {
        when:
        def result = TextTemplates.inspect(template(source), TextOutputKind.MARKDOWN_SOURCE)

        then:
        verifyAll {
            if (refused == null) {
                assert result instanceof TextInspection.Declared
                assert result.fields() == fields
            } else {
                assert result == new TextInspection.Misplaced(TextPlacementRefusal.MARKDOWN_POSITION, refused)
            }
        }

        where:
        source                                                 || refused                    | fields
        ''                                                     || null                       | []
        '{{#entries}}\n- {{caption}}\n{{/entries}}'             || null                       |
            [new PlacedField.Part('entries', [new TemplatePosition(1, 1)],
                [new PlacedField.Text('caption', [new TemplatePosition(2, 3)])])]
        '[caption]({{detail}})'                                || new TemplatePosition(1, 11) | []
    }

    def 'a retained byte order mark is removed before measuring the rendered Markdown source'() {
        given:
        def limits = TextLimits.builder().markdownLimits(MarkdownLimits.builder().maximumSourceCharacters(3).build()).build()
        def values = TemplateValues.builder().build()

        when:
        def prepared = TextTemplates.prepareFill(template('\uFEFF' + source), values, limits, TextOutputKind.MARKDOWN_SOURCE)
        def result = prepared instanceof TextPreparation.Ready ? prepared.prepared().fill() : prepared.failure()

        then:
        result == expected

        where:
        source || expected
        'end'  || new TextFill.Filled('end')
        'ends' || new TextFill.Limited(TextLimit.MARKDOWN_STRUCTURE)
    }

    def 'a prepared section projects its visible layout and freezes the distinct uses with no hidden value use'() {
        given:
        def tree = ValueTree.builder(new JsonObject([new JsonMember('caption', new JsonString('**draft**')),
            new JsonMember('detail', new JsonString('**approved**')), new JsonMember('hidden', JsonNull.NULL)]))
            .facts([textFact(CAPTION), textFact(DETAIL), new PositionFact.Hidden(HIDDEN_VALUE)])
            .intents([new PositionIntent(CAPTION, RenderIntent.TEXT)]).build()
        def request = layout(BODY, SECTION).tree(tree).build()
        def ready = TextTemplates.prepare(request).prepared()

        when:
        def section = ready.takeReportSection(PreparedText.ReportFormat.PLAIN_TEXT, ALLOWANCE)

        then:
        verifyAll {
            section instanceof PreparedText.ReportPreparation.Ready
            section.section().text == '**draft** **draft**\n\napproved\n\n' + HIDDEN.literal()
            section.section().consumption().uses() == [new ValueConsumption.Use(CAPTION, ValueUse.INSERTED),
                new ValueConsumption.Use(CAPTION, ValueUse.EFFECTIVE_INTENT), new ValueConsumption.Use(DETAIL, ValueUse.INSERTED)]
        }
    }

    def 'an oversized report #site pins source refusal to the section and to a value only when applicable'() {
        given:
        def source = position == null ? VALUE : '{{detail}}'
        def tree = position == null ? EMPTY : detail()
        def limits = TextLimits.builder().markdownLimits(MarkdownLimits.builder().maximumSourceCharacters(VALUE.length() - 1).build()).build()
        def request = layout(source, SECTION).tree(tree).limits(limits).build()

        when:
        def result = TextTemplates.prepare(request)

        then:
        result == new TextPreparation.ReportRefused(new ReportMarkdownRefusal(
            MarkdownRefusal.SOURCE_LIMIT, SECTION, Optional.ofNullable(position)))

        where:
        site       || position
        'template' || null
        'value'    || DETAIL
    }

    def 'an insufficient batch budget refuses the whole Markdown source before opening a prepared section'() {
        given:
        def request = layout('{{detail}}', SECTION).tree(detail()).build()
        def allowance = TextPreparationAllowance.builder().markdownSourceCharacters(characters).build()

        when:
        def result = TextTemplates.prepare(request, allowance)

        then:
        result == new TextPreparation.Limited(TextPreparationAllowance.Counter.MARKDOWN_SOURCE_CHARACTERS)

        where:
        characters << [0, VALUE.length()]
    }

    def 'a marker in a link destination reports the original slot after the byte-order mark'() {
        given:
        def request = layout('\uFEFF[Title]({{detail}})', SECTION).tree(detail()).build()

        when:
        def result = TextTemplates.prepare(request)

        then:
        result == new TextPreparation.Refused(new TextFill.Misplaced(TextPlacementRefusal.MARKDOWN_POSITION,
            new TextPlacement.ReportSection(SECTION, new TemplatePosition(1, 10)), Optional.of(DETAIL)))
    }

    def 'plain composition drops empty sections and places separators only between visible blocks'() {
        given:
        def sections = ['', 'First **entry**', '', 'Second entry', ''].withIndex().collect { source, index ->
            def ready = TextTemplates.prepare(layout(source, index).build()).prepared()
            def block = ready.takeReportSection(PreparedText.ReportFormat.PLAIN_TEXT, ALLOWANCE)
            if (source.isEmpty()) {
                assert block instanceof PreparedText.ReportPreparation.Empty
                return null
            }
            assert block instanceof PreparedText.ReportPreparation.Ready
            new TextRequest.ReportSection(index, block.section())
        }.findAll { it != null }
        def request = main(prefix, TextOutputKind.PLAIN_TEXT).reportSections(sections).build()

        when:
        def result = TextTemplates.prepare(request).prepared().fill()

        then:
        result == new TextFill.Filled(expected)

        where:
        prefix   || expected
        ''       || 'First entry\n\nSecond entry'
        'Opening' || 'Opening\n\nFirst entry\n\nSecond entry'
    }

    private static ValueTree detail() {
        ValueTree.builder(new JsonObject([new JsonMember('detail', new JsonString(VALUE))])).facts([textFact(DETAIL)]).build()
    }

    private static PositionFact.Scalar textFact(ValuePosition position) {
        new PositionFact.Scalar(position, ScalarKind.MULTI_LINE_TEXT, Optional.empty())
    }
}
