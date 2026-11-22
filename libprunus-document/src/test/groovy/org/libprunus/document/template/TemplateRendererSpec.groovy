package org.libprunus.document.template

import java.nio.charset.StandardCharsets
import org.libprunus.document.template.fixture.Utf8Class
import spock.lang.Specification

class TemplateRendererSpec extends Specification {
    private static final int CHARACTERS_PAST_ANY_BUDGET = 10


    def 'a field renders the raw text of a text or a markdown value'() {
        expect:
        TemplateRenderer.render([new TemplateNode.Field('group')], values) == '*code*'

        where:
        values << [TemplateValues.builder().text('group', '*code*').build(), TemplateValues.builder().markdown('group', '*code*').build()]
    }

    def 'fits is true when the budget is exactly the total UTF-8 length of literals, fields and part items or one byte above it, and false one byte below it'() {
        given:
        def nodes = [
            new TemplateNode.Literal('é'),
            new TemplateNode.Field('group'),
            new TemplateNode.Repeat('batch', [new TemplateNode.Literal('['), new TemplateNode.Field('details'), new TemplateNode.Literal(']')])]
        def values = TemplateValues.builder()
                .text('group', '€')
                .part('batch', ['a', '😀'].collect { TemplateValues.builder().text('details', it).build() })
                .build()
        def total = ['é', '€', '[a]', '[😀]'].sum { utf8Bytes(it) }

        expect:
        verifyAll {
            TemplateRenderer.fits(nodes, values, total)
            TemplateRenderer.fits(nodes, values, total + 1)
            !TemplateRenderer.fits(nodes, values, total - 1)
        }
    }

    def 'fits counts a Markdown field as raw text and a part with no items as nothing'() {
        given:
        def markdown = '**é**'
        def skippedBody = 'zzzz'
        def values = TemplateValues.builder().markdown('group', markdown).part('batch', []).build()
        def nodes = [new TemplateNode.Field('group'), new TemplateNode.Repeat('batch', [new TemplateNode.Literal(skippedBody)])]
        def total = utf8Bytes(markdown)

        expect:
        verifyAll {
            TemplateRenderer.fits(nodes, values, total)
            !TemplateRenderer.fits(nodes, values, total - 1)
        }
    }

    def 'fits is false when an earlier item already exceeds the budget whatever follows it'() {
        given:
        def firstItem = 'abcdef'
        def nodes = [new TemplateNode.Repeat('batch', [new TemplateNode.Field('details')]), new TemplateNode.Literal('tail')]
        def values = TemplateValues.builder()
                .part('batch', [firstItem, 'g'].collect { TemplateValues.builder().text('details', it).build() })
                .build()
        def budgetBelowFirstItem = utf8Bytes(firstItem) - 1

        expect:
        !TemplateRenderer.fits(nodes, values, budgetBelowFirstItem)
    }

    def 'fits counts exactly the UTF-8 length of what render writes for literals, fields, a Markdown value and several part items'() {
        given:
        def wellFormed = Utf8Class.values().findAll { it.wellFormed }*.sample
        def nodes = [
            new TemplateNode.Literal('Total: '),
            new TemplateNode.Field('owner'),
            new TemplateNode.Literal('\n'),
            new TemplateNode.Field('notes'),
            new TemplateNode.Repeat('batch', [new TemplateNode.Literal('- '), new TemplateNode.Field('details'), new TemplateNode.Literal('\n')])]
        def values = TemplateValues.builder()
                .text('owner', wellFormed.join())
                .markdown('notes', '**' + wellFormed.join() + '**')
                .part('batch', wellFormed.collect { TemplateValues.builder().text('details', it).build() })
                .build()
        def renderedBytes = utf8Bytes(TemplateRenderer.render(nodes, values))

        expect:
        verifyAll {
            wellFormed.size() > 1
            TemplateRenderer.fits(nodes, values, renderedBytes)
            !TemplateRenderer.fits(nodes, values, renderedBytes - 1)
        }
    }

    def 'fits counts a high surrogate ending one node and a low surrogate starting the next as three bytes each'() {
        given:
        def nodes = [new TemplateNode.Field('high'), new TemplateNode.Field('low')]
        def values = TemplateValues.builder()
                .text('high', Utf8Class.LONE_HIGH_SURROGATE.sample)
                .text('low', Utf8Class.LONE_LOW_SURROGATE.sample)
                .build()
        def total = 2 * Utf8Class.LONE_SURROGATE_BYTES

        expect:
        verifyAll {
            TemplateRenderer.fits(nodes, values, total)
            !TemplateRenderer.fits(nodes, values, total - 1)
        }
    }

    def 'boundedUtf8Length counts the bytes of each class, class edges included, and takes a lone surrogate, high or low, as three'() {
        expect:
        TemplateRenderer.boundedUtf8Length(byteClass.sample * repeats, Long.MAX_VALUE) == byteClass.countedBytes() * repeats

        where:
        [byteClass, repeats] << [Utf8Class.values().toList(), [1, 3]].combinations()
    }

    def 'boundedUtf8Length counts each class edge as the JDK UTF-8 encoder does'() {
        given:
        def text = Character.toString(codePoint)

        expect:
        TemplateRenderer.boundedUtf8Length(text, Long.MAX_VALUE) == utf8Bytes(text)

        where:
        codePoint << [0x7E, 0x7F, 0x80, 0x7FF, 0x800, 0xFFFF]
    }

    def 'boundedUtf8Length counts a surrogate pair as four only when a high surrogate is followed by a low one'() {
        given:
        def text = segments*.sample.join()

        expect:
        TemplateRenderer.boundedUtf8Length(text, Long.MAX_VALUE) == segments*.countedBytes().sum(0)

        where:
        segments << [
            [Utf8Class.SURROGATE_PAIR],
            [Utf8Class.LONE_HIGH_SURROGATE, Utf8Class.SURROGATE_PAIR],
            [Utf8Class.LONE_LOW_SURROGATE, Utf8Class.LONE_HIGH_SURROGATE],
            [Utf8Class.LONE_HIGH_SURROGATE, Utf8Class.ASCII],
            []
        ]
    }

    def 'boundedUtf8Length of a text longer than the budget stops at the count of the first character past the budget'() {
        given:
        def width = byteClass.countedBytes()

        expect:
        TemplateRenderer.boundedUtf8Length(byteClass.sample * CHARACTERS_PAST_ANY_BUDGET, budget) == (budget.intdiv(width) + 1) * width

        where:
        [byteClass, budget] << [Utf8Class.values().toList(), [0L, 2L, 8L]].combinations()
    }

    def 'boundedUtf8Length of a text not longer than the budget is its exact length'() {
        given:
        def text = '€é'

        expect:
        TemplateRenderer.boundedUtf8Length(text, utf8Bytes(text) + extraBudget) == utf8Bytes(text)

        where:
        extraBudget << [0L, 1L]
    }

    def 'a field whose value is a part is a programming error'() {
        when:
        TemplateRenderer.render([new TemplateNode.Field('group')], TemplateValues.builder().part('group', []).build())

        then:
        IllegalArgumentException refusal = thrown()
        refusal.message == 'A part is not text: group'
    }

    def 'a repeated part whose value is text of either kind is a programming error'() {
        when:
        TemplateRenderer.render([new TemplateNode.Repeat('group', [])], values)

        then:
        IllegalArgumentException refusal = thrown()
        refusal.message == 'Text is not a part: group'

        where:
        values << [TemplateValues.builder().text('group', 'x').build(), TemplateValues.builder().markdown('group', 'x').build()]
    }

    private static int utf8Bytes(String text) {
        text.getBytes(StandardCharsets.UTF_8).length
    }
}
