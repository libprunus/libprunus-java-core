package org.libprunus.document.template.syntax

import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.fixture.Utf8Class
import org.libprunus.document.text.output.TextFill
import org.libprunus.document.text.output.TextLimits
import org.libprunus.document.text.output.TextTemplates
import spock.lang.Specification

class TemplateRendererSpec extends Specification {
    def 'each occurrence of a field in repeated rows contributes its complete encoded width'() {
        given:
        def value = 'é' * 256
        def rows = [value, '😀'].collect { TemplateValues.builder().text('body', it).build() }
        def values = TemplateValues.builder().part('rows', rows).build()
        def output = value * 2 + '😀😀'
        def limits = TextLimits.builder().maximumOutputBytes(output.getBytes('UTF-8').length + delta).build()

        when:
        def result = TextTemplates.fill('{{#rows}}{{body}}{{body}}{{/rows}}', values, limits)

        then:
        result == (delta < 0 ? new TextFill.TooLarge() : new TextFill.Filled(output))

        where:
        delta << [-1, 0, 1]
    }

    def 'strict UTF-8 measures every scalar class and refuses a lone surrogate wherever it first occurs'() {
        given:
        def values = TemplateValues.builder().text('part', character.sample * count).build()
        def output = 'x' + character.sample * count
        def bytes = character.wellFormed ? output.getBytes('UTF-8').length : 8 * count
        def limits = TextLimits.builder().maximumOutputBytes(bytes + delta).build()

        when:
        def result = TextTemplates.fill('x{{part}}', values, limits)

        then:
        result == (!character.wellFormed ? new TextFill.InvalidUnicode()
                : delta < 0 ? new TextFill.TooLarge() : new TextFill.Filled(output))

        where:
        [character, count, delta] << [Utf8Class.values().toList(), [1, 3, 10], [-1, 0, 1]].combinations()
    }

    def 'a limit and a malformed pair are settled in the order the emitted fragments prove them'() {
        given:
        def values = TemplateValues.builder().text('first', first).text('second', second).build()

        when:
        def result = TextTemplates.fill('{{first}}{{second}}', values, TextLimits.builder().maximumOutputBytes(limit).build())

        then:
        result == expected

        where:
        first                               | second                             | limit || expected
        Utf8Class.LONE_HIGH_SURROGATE.sample | Utf8Class.LONE_LOW_SURROGATE.sample | 4     || new TextFill.Filled('😀')
        Utf8Class.LONE_HIGH_SURROGATE.sample | Utf8Class.LONE_LOW_SURROGATE.sample | 3     || new TextFill.TooLarge()
        Utf8Class.LONE_HIGH_SURROGATE.sample | 'ab'                               | 1     || new TextFill.InvalidUnicode()
        'ab'                                | Utf8Class.LONE_HIGH_SURROGATE.sample | 1     || new TextFill.TooLarge()
        ''                                  | Utf8Class.LONE_LOW_SURROGATE.sample  | 1     || new TextFill.InvalidUnicode()
        Utf8Class.LONE_HIGH_SURROGATE.sample | ''                                  | 1     || new TextFill.InvalidUnicode()
    }
}
