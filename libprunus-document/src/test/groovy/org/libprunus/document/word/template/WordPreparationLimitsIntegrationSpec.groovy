package org.libprunus.document.word.template

import org.libprunus.document.markdown.MarkdownSource
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.text.output.TextLimits
import org.libprunus.document.text.preparation.TextPreparationAllowance
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.Specification

class WordPreparationLimitsIntegrationSpec extends Specification {
    private static final int SEARCH_CEILING = 100_000
    private static final int SMALL_ITEMS = 10
    private static final int LARGE_ITEMS = 20
    private static final int MANY_ITEMS = 5_000

    private static byte[] groupTemplate() {
        WordTemplateBuilder.template()
                .paragraph('{{#group}}')
                .paragraph('{{name}}')
                .paragraph('{{/group}}')
                .build()
    }

    private static TemplateValues emptyItems(int count) {
        TemplateValues.builder()
                .part('group', (0..<count).collect { TemplateValues.builder().text('name', '').build() })
                .build()
    }

    private static FillRun fill(TemplateValues values, long units, Map<String, Object> overrides = [:]) {
        FillRun.of(groupTemplate(), values,
                WordLimitsBuilder.limits([maximumExpansionUnits: units, maximumItems: SEARCH_CEILING] + overrides))
    }

    private static long smallestAcceptedUnits(TemplateValues values) {
        long refusedBudget = 1
        long acceptedBudget = SEARCH_CEILING
        while (acceptedBudget - refusedBudget > 1) {
            long middle = (refusedBudget + acceptedBudget).intdiv(2)
            if (fill(values, middle).result instanceof WordFill.Filled) acceptedBudget = middle
            else refusedBudget = middle
        }
        acceptedBudget
    }

    def 'the smallest expansion budget accepts a list of empty items and one unit less refuses it'() {
        given:
        def values = emptyItems(count)
        long exact = smallestAcceptedUnits(values)

        when:
        def accepted = fill(values, exact)
        def refused = fill(values, exact - 1)

        then:
        verifyAll {
            accepted.result instanceof WordFill.Filled
            refused.result instanceof WordFill.ExpansionLimit
            refused.bytes.length == 0
        }

        where:
        count << [SMALL_ITEMS, LARGE_ITEMS]
    }

    def 'more empty items need a larger budget and a very long list is refused by the budget that fits a short one'() {
        given:
        long smallBudget = smallestAcceptedUnits(emptyItems(SMALL_ITEMS))

        expect:
        verifyAll {
            smallestAcceptedUnits(emptyItems(LARGE_ITEMS)) > smallBudget
            fill(emptyItems(MANY_ITEMS), smallBudget).result instanceof WordFill.ExpansionLimit
        }
    }

    def 'an item count over the limit wins over a value over its character limit in the same fill'() {
        given:
        def values = TemplateValues.builder()
                .part('group', (0..<6).collect { TemplateValues.builder().text('name', 'x' * 20).build() })
                .build()

        when:
        def run = FillRun.of(groupTemplate(), values,
                WordLimitsBuilder.limits(maximumItems: 5, maximumValueCharacters: 10))

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.TOO_MANY_ITEMS, ValuePosition.ROOT.member('group'))
            run.bytes.length == 0
        }
    }

    def 'a value over its character limit is refused when the items are within their limit'() {
        given:
        def values = TemplateValues.builder()
                .part('group', [TemplateValues.builder().text('name', 'x' * 20).build()])
                .build()

        when:
        def run = FillRun.of(groupTemplate(), values,
                WordLimitsBuilder.limits(maximumItems: 5, maximumValueCharacters: 10))

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.VALUE_TOO_LONG,
                    ValuePosition.ROOT.member('group').index(0).member('name'))
            run.bytes.length == 0
        }
    }

    def 'a tie between the batch and the individual allowance is attributed to the batch at every classification point'() {
        expect:
        verifyAll {
            WordPreparationAllowance.Bound.binding(batch, individual) == word
            MarkdownSource.SectionBound.binding(batch, individual) == section
        }

        where:
        batch | individual || word                                    | section
        5     | 5          || WordPreparationAllowance.Bound.BATCH      | MarkdownSource.SectionBound.BATCH
        4     | 5          || WordPreparationAllowance.Bound.BATCH      | MarkdownSource.SectionBound.BATCH
        6     | 5          || WordPreparationAllowance.Bound.INDIVIDUAL | MarkdownSource.SectionBound.INDIVIDUAL
    }

    def 'the Word and text limits start from the one default expansion unit allowance'() {
        expect:
        verifyAll {
            WordLimitsBuilder.limits().maximumExpansionUnits() == TextPreparationAllowance.DEFAULT_EXPANSION_UNITS
            TextLimits.builder().build().newMemberBudget().remaining(TextPreparationAllowance.Counter.PLAN_UNITS) ==
                    TextPreparationAllowance.DEFAULT_EXPANSION_UNITS
        }
    }
}
