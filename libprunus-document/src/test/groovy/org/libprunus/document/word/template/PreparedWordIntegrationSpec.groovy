package org.libprunus.document.word.template

import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.mapping.ValueConsumption
import org.libprunus.document.template.mapping.ValueUse
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.word.fixture.BaseTemplates
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.ExternalRelationships
import org.libprunus.document.word.inspection.WordInspection
import org.libprunus.document.word.inspection.WordRejection
import org.libprunus.document.word.markdown.content.WordMarkdownConversion
import org.libprunus.document.word.packagefile.WordPolicy
import org.libprunus.document.word.template.fixture.FillRun
import spock.lang.Specification

class PreparedWordIntegrationSpec extends Specification {
    private final byte[] template = WordTemplateBuilder.template().paragraph('{{label}}').build()
    private final TemplateValues values = TemplateValues.builder().markdown('label', '*text*').build()

    def 'preparation retains measured input and Markdown and can fill the checked template only once'() {
        given:
        def allowance = WordPreparationAllowance.builder().templateBytes(template.length).markdownSourceCharacters(6).build()
        def ready = WordTemplates.prepare(new ByteArrayInputStream(template), values, WordLimitsBuilder.limits(), WordPolicy.DEFAULT, allowance)
        def output = new ByteArrayOutputStream()
        def retry = new ByteArrayOutputStream()

        when:
        def result = ready.prepared().write(output)

        then:
        verifyAll {
            result == new WordFill.Filled(new ValueConsumption([
                new ValueConsumption.Use(ValuePosition.ROOT.member('label'), ValueUse.INSERTED)
            ]))
            WordReadback.of(output.toByteArray()).bodyTexts() == ['text']
            ready.prepared().retention().templateBytes() == template.length
            ready.prepared().retention().expandedInputBytes() > 0
            ready.prepared().retention().markdownSourceCharacters() == 6
            ready.prepared().retention().planUnits() > 0
            ready.prepared().retention().plannedXmlUtf8Bytes() > 0
        }

        when:
        ready.prepared().write(retry)

        then:
        thrown(IllegalStateException)
        retry.size() == 0

        cleanup:
        ready?.prepared()?.close()
    }

    def 'closing an unwritten preparation prevents later output'() {
        given:
        def ready = FillRun.prepareScalarLists(template: new ByteArrayInputStream(template), values: values,
                limits: WordLimitsBuilder.limits(), policy: WordPolicy.DEFAULT)
        def output = new ByteArrayOutputStream()
        ready.prepared().close()

        when:
        ready.prepared().write(output)

        then:
        thrown(IllegalStateException)
        output.size() == 0
    }

    def 'the smaller template allowance determines refusal and ties are attributed to the batch'() {
        given:
        long shorter = template.length - 1
        def limits = WordLimitsBuilder.limits(maximumTemplateBytes: individualFits ? template.length : shorter)
        def allowance = WordPreparationAllowance.builder().templateBytes(batchFits ? template.length : shorter).build()

        expect:
        WordTemplates.prepare(new ByteArrayInputStream(template), values, limits, WordPolicy.DEFAULT, allowance) ==
                new WordPreparation.Limited(WordPreparationAllowance.Counter.TEMPLATE_BYTES, bound)

        where:
        individualFits | batchFits || bound
        true           | false     || WordPreparationAllowance.Bound.BATCH
        false          | false     || WordPreparationAllowance.Bound.BATCH
        false          | true      || WordPreparationAllowance.Bound.INDIVIDUAL
    }

    def 'each batch limit names the first counter exceeded'() {
        given:
        def allowance = WordPreparationAllowance.builder()."$setter"(0L).build()

        expect:
        WordTemplates.prepare(new ByteArrayInputStream(template), values, WordLimitsBuilder.limits(), WordPolicy.DEFAULT, allowance) ==
                new WordPreparation.Limited(counter, WordPreparationAllowance.Bound.BATCH)

        where:
        setter                     || counter
        'expandedInputBytes'       || WordPreparationAllowance.Counter.EXPANDED_INPUT_BYTES
        'planUnits'                || WordPreparationAllowance.Counter.PLAN_UNITS
        'plannedXmlUtf8Bytes'      || WordPreparationAllowance.Counter.PLANNED_XML_UTF8_BYTES
        'markdownSourceCharacters' || WordPreparationAllowance.Counter.MARKDOWN_SOURCE_CHARACTERS
    }

    def 'inspection inventories additional relationship types while writing requires exact permission'() {
        given:
        byte[] base = BaseTemplates.withMetadata('Opening')
        def input = { new ByteArrayInputStream(base) }
        def limits = WordLimitsBuilder.limits()
        def emptyValues = TemplateValues.builder().build()
        def inventory = new ExternalRelationships([BaseTemplates.ATTACHED_TEMPLATE_RELATIONSHIP])
        def rejection = WordRejection.EXTERNAL_RELATIONSHIP_NOT_ALLOWED
        def lookalike = new WordPolicy(new ExternalRelationships([BaseTemplates.ATTACHED_TEMPLATE_RELATIONSHIP + '/']))
        def fillOutput = new ByteArrayOutputStream()
        def conversionOutput = new ByteArrayOutputStream()
        def acceptedOutput = new ByteArrayOutputStream()

        when:
        def inspection = WordTemplates.inspect(input(), limits)
        def filled = WordTemplates.fill(input(), emptyValues, limits, fillOutput)
        def converted = WordMarkdownConversion.convert(input(), 'next', limits, conversionOutput)
        def refused = FillRun.prepareScalarLists(template: input(), values: emptyValues, limits: limits, policy: lookalike)
        def allowed = FillRun.prepareScalarLists(template: input(), values: emptyValues, limits: limits,
                policy: new WordPolicy(inventory))
        def accepted = allowed.prepared().write(acceptedOutput)

        then:
        verifyAll {
            inspection == new WordInspection.Declared([], inventory)
            filled == new WordFill.Rejected(rejection)
            converted == new WordMarkdownConversion.BaseConversion.Rejected(rejection)
            refused == new WordPreparation.Refused(new WordFill.Rejected(rejection))
            allowed.prepared().externalRelationships() == inventory
            accepted == new WordFill.Filled()
            WordReadback.of(acceptedOutput.toByteArray()).bodyTexts() == ['Opening']
            OutputPackage.relationshipsOfType(acceptedOutput.toByteArray(), BaseTemplates.ATTACHED_TEMPLATE_RELATIONSHIP)*.target == [BaseTemplates.TEMPLATE_TARGET]
            fillOutput.size() == 0
            conversionOutput.size() == 0
        }

        cleanup:
        if (allowed instanceof WordPreparation.Ready) allowed.prepared().close()
    }
}
