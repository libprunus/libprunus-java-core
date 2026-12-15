package org.libprunus.document

import org.libprunus.document.template.PlacedField
import org.libprunus.document.template.TemplateValueMismatch
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.text.output.TextFill
import org.libprunus.document.text.output.TextInspection
import org.libprunus.document.text.output.TextTemplates
import org.libprunus.document.text.output.fixture.TextLimitsFixtures
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordInspection
import org.libprunus.document.word.template.WordFill
import org.libprunus.document.word.template.WordTemplates
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.Specification

class TemplateLiteralSuffixIntegrationSpec extends Specification {
    private static final String TEMPLATE = 'Inventory: {{items[]}}.'
    private static final String FIELD_NAME = 'items[]'
    private static final String TAG_TEMPLATE = 'Inventory: {{tag[]}}.'
    private static final String TAG_FIELD_NAME = 'tag[]'
    private static final String VALUE = 'paper clips'
    private static final String FILLED_TEXT = 'Inventory: paper clips.'

    def 'text inspection declares the bracket suffix as part of the text field name'() {
        when:
        def result = TextTemplates.inspect(TEMPLATE)

        then:
        result instanceof TextInspection.Declared
        result.fields().size() == 1
        verifyAll {
            result.fields().first() instanceof PlacedField.Text
            result.fields().first().name() == FIELD_NAME
        }
    }

    def 'text filling replaces the marker from a text value keyed by the full name'() {
        given:
        def limits = TextLimitsFixtures.limits()
        def values = TemplateValues.builder().text(FIELD_NAME, VALUE).build()

        when:
        def result = TextTemplates.fill(TEMPLATE, values, limits)

        then:
        result == new TextFill.Filled(FILLED_TEXT)
    }

    def 'text filling reports the full field name missing when only the bare name is supplied'() {
        given:
        def limits = TextLimitsFixtures.limits()
        def values = TemplateValues.builder().text('items', VALUE).build()

        when:
        def result = TextTemplates.fill(TEMPLATE, values, limits)

        then:
        result instanceof TextFill.Unfilled
        verifyAll {
            result.reason() == TemplateValueMismatch.MISSING_VALUE
            result.value() == FIELD_NAME
        }
    }

    def 'Word inspection declares the bracket suffix as part of the text field name'() {
        given:
        def template = wordTemplate(source)
        def limits = WordLimitsBuilder.limits()

        when:
        def result = WordTemplates.inspect(template, limits)

        then:
        result instanceof WordInspection.Declared
        result.fields().size() == 1
        verifyAll {
            result.fields().first() instanceof PlacedField.Text
            result.fields().first().name() == fieldName
        }

        where:
        source       || fieldName
        TEMPLATE     || FIELD_NAME
        TAG_TEMPLATE || TAG_FIELD_NAME
    }

    def 'Word filling replaces the marker from a text value keyed by the full name'() {
        given:
        def template = wordTemplate(source)
        def limits = WordLimitsBuilder.limits()
        def values = TemplateValues.builder().text(fieldName, VALUE).build()
        def output = new ByteArrayOutputStream()

        when:
        def result = WordTemplates.fill(template, values, limits, output)

        then:
        result instanceof WordFill.Filled
        output.size() > 0
        WordReadback.of(output.toByteArray()).bodyTexts() == [FILLED_TEXT]

        where:
        source       | fieldName
        TEMPLATE     | FIELD_NAME
        TAG_TEMPLATE | TAG_FIELD_NAME
    }

    def 'Word filling reports the full field name missing when only the bare name is supplied and writes no bytes'() {
        given:
        def template = wordTemplate(TEMPLATE)
        def limits = WordLimitsBuilder.limits()
        def values = TemplateValues.builder().text('items', VALUE).build()
        def output = new ByteArrayOutputStream()

        when:
        def result = WordTemplates.fill(template, values, limits, output)

        then:
        result instanceof WordFill.Unfilled
        verifyAll {
            result.reason() == WordValueRefusal.MISSING_VALUE
            result.value() == FIELD_NAME
            output.size() == 0
        }
    }

    private static ByteArrayInputStream wordTemplate(String source) {
        new ByteArrayInputStream(WordTemplateBuilder.documentOf([source]))
    }
}
