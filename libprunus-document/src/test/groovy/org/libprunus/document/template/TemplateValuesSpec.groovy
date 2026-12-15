package org.libprunus.document.template

import static org.libprunus.document.template.TemplateValueMismatch.MISSING_VALUE
import static org.libprunus.document.template.TemplateValueMismatch.UNDECLARED_VALUE
import static org.libprunus.document.template.TemplateValueMismatch.WRONG_KIND

import org.libprunus.document.template.fixture.SampleValue
import org.libprunus.document.template.fixture.ValueKind
import org.libprunus.document.template.syntax.TemplateField
import org.libprunus.document.template.syntax.TemplateValueMatching
import org.libprunus.document.template.syntax.ValueCharacterLimits
import org.libprunus.document.template.syntax.ValuePosition
import spock.lang.Specification

class TemplateValuesSpec extends Specification {

    def "value returns what was given under the name, in the kind it was given"() {
        given:
        def batch = TemplateValues.builder().text('details', 'alpha').build()
        def values = TemplateValues.builder()
                .text('group', 'reports')
                .markdown('note', '**good**')
                .part('batch', [batch])
                .build()

        expect:
        verifyAll {
            values.value('group') == new TemplateValue.Text('reports')
            values.value('note') == new TemplateValue.Markdown('**good**')
            values.value('batch') == new TemplateValue.Part([batch])
        }
    }

    def "value for a name that was never given is refused naming the field"() {
        given:
        def values = TemplateValues.builder().text('group', 'reports').build()

        when:
        values.value('spare')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('spare')
    }

    def "matching finds nothing when each declared field has one value of a compatible kind"() {
        expect:
        TemplateValueMatching.mismatch(values, fields) == Optional.empty()

        where:
        fields                                                                  | values
        []                                                                      | TemplateValues.builder().build()
        [new TemplateField.Text('label')]                                       | TemplateValues.builder().text('label', 'x').build()
        [new TemplateField.Text('label')]                                       | TemplateValues.builder().text('label', '').build()
        [new TemplateField.Text('label')]                                       | TemplateValues.builder().markdown('label', '**x**').build()
        [new TemplateField.Text('label'), new TemplateField.Text('code')]       | TemplateValues.builder().text('code', 'y').text('label', 'x').build()
        [new TemplateField.Part('batch', [])]                                   | TemplateValues.builder().part('batch', []).build()
        [new TemplateField.Part('batch', [new TemplateField.Text('details')])]  | TemplateValues.builder().part('batch', [
                TemplateValues.builder().text('details', 'alpha').build(),
                TemplateValues.builder().markdown('details', '_beta_').build()]).build()
    }

    def "matching reports a missing, undeclared or wrong-kind value with its reason and its display path"() {
        when:
        def mismatch = TemplateValueMatching.mismatch(values, fields)

        then:
        verifyAll {
            mismatch.isPresent()
            mismatch.get().reason() == reason
            mismatch.get().value() == offender
        }

        where:
        fields                                                                    | values                                                                       || reason         | offender
        [new TemplateField.Text('label')]                                         | TemplateValues.builder().build()                                             || MISSING_VALUE   | 'label'
        [new TemplateField.Text('label'), new TemplateField.Text('code')]         | TemplateValues.builder().text('label', 'x').build()                          || MISSING_VALUE   | 'code'
        []                                                                        | TemplateValues.builder().text('spare', 'x').build()                         || UNDECLARED_VALUE | 'spare'
        [new TemplateField.Text('label')]                                         | TemplateValues.builder().text('label', 'x').text('spare', 'y').build()      || UNDECLARED_VALUE | 'spare'
        [new TemplateField.Text('label')]                                         | TemplateValues.builder().part('label', []).build()                           || WRONG_KIND      | 'label'
        [new TemplateField.Part('batch', [])]                                     | TemplateValues.builder().text('batch', 'x').build()                          || WRONG_KIND      | 'batch'
        [new TemplateField.Part('batch', [])]                                     | TemplateValues.builder().markdown('batch', 'x').build()                      || WRONG_KIND      | 'batch'
    }

    def "matching names a value inside a part item as part[index].field with a 0-based index"() {
        given:
        def fields = [new TemplateField.Part('batch', [new TemplateField.Text('details'), new TemplateField.Text('amount')])]
        def values = TemplateValues.builder().part('batch', items).build()

        when:

        def mismatch = TemplateValueMatching.mismatch(values, fields)


        then:

        verifyAll {

            mismatch.isPresent()

            mismatch.get().reason() == reason

            mismatch.get().value() == offender

        }

        where:
        items                                                                                                || reason          | offender
        [TemplateValues.builder().text('details', 'alpha').build()]                                           || MISSING_VALUE   | 'batch[0].amount'
        [TemplateValues.builder().text('details', 'alpha').text('amount', '1').text('colour', 'red').build()] || UNDECLARED_VALUE | 'batch[0].colour'
        [TemplateValues.builder().text('details', 'alpha').part('amount', []).build()]                        || WRONG_KIND      | 'batch[0].amount'
        [TemplateValues.builder().text('details', 'alpha').text('amount', '1').build(),
         TemplateValues.builder().text('details', 'beta').build()]                                           || MISSING_VALUE   | 'batch[1].amount'
    }

    def "matching reports the first failure in declaration order, then item order, when several values fail"() {
        when:
        def mismatch = TemplateValueMatching.mismatch(values, fields)

        then:
        verifyAll {
            mismatch.isPresent()
            mismatch.get().reason() == reason
            mismatch.get().value() == offender
        }

        where:
        fields                                                                      | values                                                                  || reason         | offender
        [new TemplateField.Text('label'), new TemplateField.Text('code')]           | TemplateValues.builder().build()                                        || MISSING_VALUE  | 'label'
        [new TemplateField.Text('label'), new TemplateField.Text('code')]           | TemplateValues.builder().part('label', []).build()                      || MISSING_VALUE  | 'code'
        [new TemplateField.Text('label'), new TemplateField.Text('code')]           | TemplateValues.builder().text('label', 'x').text('spare', 'y').build() || MISSING_VALUE  | 'code'
        [new TemplateField.Text('label')]                                           | TemplateValues.builder().text('spare', 'y').build()                    || MISSING_VALUE  | 'label'
        [new TemplateField.Text('label'), new TemplateField.Part('batch', [new TemplateField.Text('details')])] |
                TemplateValues.builder().text('label', 'x').part('batch', [
                        TemplateValues.builder().text('details', 'a').build(),
                        TemplateValues.builder().build(),
                        TemplateValues.builder().text('colour', 'r').build()]).build()                                                                 || MISSING_VALUE  | 'batch[1].details'
        [new TemplateField.Part('batch', [new TemplateField.Text('details')]), new TemplateField.Text('label')] |
                TemplateValues.builder().part('batch', [TemplateValues.builder().build()]).build()                                                       || MISSING_VALUE  | 'batch[0].details'
    }

    def "matching names the first undeclared value in the order the builder received them"() {
        given:
        def builder = TemplateValues.builder().text('label', 'x')
        extras.each { builder.text(it, 'y') }
        def values = builder.build()

        when:
        def mismatch = TemplateValueMatching.mismatch(values, [new TemplateField.Text('label')])

        then:
        verifyAll {
            mismatch.isPresent()
            mismatch.get().reason() == UNDECLARED_VALUE
            mismatch.get().value() == extras.first()
        }

        where:
        extras << [['spare', 'extra'], ['extra', 'spare'], ['other', 'spare', 'extra']]
    }

    def "a null text or Markdown value is refused and nothing is stored under its name"() {
        given:
        def builder = TemplateValues.builder()

        when:
        kind.add(builder, 'group', null)

        then:
        thrown(NullPointerException)
        TemplateValueMatching.mismatch(builder.build(), []) == Optional.empty()

        where:
        kind << ValueKind.values().toList()
    }

    def "a name whose null text or Markdown value was refused can be given a value afterwards"() {
        given:
        def builder = TemplateValues.builder()
        refuseNull(builder, kind)

        when:
        def values = kind.add(builder, 'group', 'reports').build()

        then:
        values.value('group') == expected

        where:
        kind               || expected
        ValueKind.TEXT     || new TemplateValue.Text('reports')
        ValueKind.MARKDOWN || new TemplateValue.Markdown('reports')
    }

    def "a name given twice is refused naming the field, whatever the kinds of the two values"() {
        given:
        def builder = TemplateValues.builder()
        first.addTo(builder, 'group')

        when:
        second.addTo(builder, 'group')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('group')

        where:
        [first, second] << [SampleValue.values().toList(), SampleValue.values().toList()].combinations()
    }

    def "the items of a part value are not changed by later changes to the caller's list"() {
        given:
        def batch = TemplateValues.builder().text('details', 'alpha').build()
        def items = [batch]
        def values = TemplateValues.builder().part('batch', items).build()

        when:
        items.add(TemplateValues.builder().text('details', 'beta').build())
        items.clear()

        then:
        values.value('batch') == new TemplateValue.Part([batch])
    }

    def "a visible empty row is missing its values while a hidden row declares none and equals no visible shape"() {
        given:
        def fields = [new TemplateField.Part('batch', [new TemplateField.Text('details')])]

        when:
        def mismatch = TemplateValueMatching.mismatch(TemplateValues.builder().part('batch', [row]).build(), fields)

        then:
        verifyAll {
            mismatch.isPresent() == missing
            mismatch.map { it.reason() }.orElse(null) == (missing ? MISSING_VALUE : null)
            mismatch.map { it.position().get() }.orElse(null) ==
                    (missing ? ValuePosition.ROOT.member('batch').index(0).member('details') : null)
            row.rowState() == state
        }

        where:
        row                                  || missing | state
        TemplateValues.builder().build()     || true    | TemplateValues.RowState.VISIBLE
        TemplateValues.hiddenRow()           || false   | TemplateValues.RowState.HIDDEN
    }

    def "a hidden scalar satisfies a text or list field while an empty visible value of another kind is the wrong kind"() {
        expect:
        verifyAll {
            TemplateValueMatching.mismatch(TemplateValues.builder().put('items', new TemplateValue.Scalar.Hidden()).build(), [new TemplateField.ScalarList('items')]) == Optional.empty()
            TemplateValueMatching.mismatch(TemplateValues.builder().put('label', new TemplateValue.Scalar.Hidden()).build(), [new TemplateField.Text('label')]) == Optional.empty()
            TemplateValueMatching.mismatch(TemplateValues.builder().text('items', '').build(), [new TemplateField.ScalarList('items')]).get().reason() == WRONG_KIND
            TemplateValueMatching.mismatch(TemplateValues.builder().textList('label', []).build(), [new TemplateField.Text('label')]).get().reason() == WRONG_KIND
        }
    }

    def "a literal dotted or bracketed name is reported as one member and never as an index path"() {
        given:
        def values = TemplateValues.builder().part('batch', [TemplateValues.builder().build()]).build()
        def fields = [new TemplateField.Part('batch', [new TemplateField.Text(name)])]

        when:
        def mismatch = TemplateValueMatching.mismatch(values, fields).get()

        then:
        verifyAll {
            mismatch.reason() == MISSING_VALUE
            mismatch.position().get().components().last() == new ValuePosition.Component.Member(name)
            mismatch.position().get().components().size() == 3
            mismatch.position().get() != ValuePosition.ROOT.member('batch').index(0).member('a').member('b')
        }

        where:
        name << ['a.b', 'a[0]']
    }

    def "the character budget accepts the last value within it and reports the first excess item by its index"() {
        given:
        def items = (0..<count).collect { 'x'.repeat(length) }
        def values = TemplateValues.builder().textList('items', items).build()

        when:
        def mismatch = TemplateValueMatching.mismatch(values, [new TemplateField.ScalarList('items')])

        then:
        verifyAll {
            mismatch.isPresent() == (firstExcess >= 0)
            mismatch.map { it.reason() }.orElse(null) == (firstExcess >= 0 ? TemplateValueMismatch.VALUE_TOO_LONG : null)
            mismatch.map { it.position().get() }.orElse(null) ==
                    (firstExcess >= 0 ? ValuePosition.ROOT.member('items').index(firstExcess) : null)
        }

        where:
        count | length                                                  || firstExcess
        16    | ValueCharacterLimits.MAXIMUM_SINGLE_VALUE_CHARACTERS    || -1
        17    | ValueCharacterLimits.MAXIMUM_SINGLE_VALUE_CHARACTERS    || 16
        2     | ValueCharacterLimits.MAXIMUM_SINGLE_VALUE_CHARACTERS + 1 || 0
    }

    def "many empty items cost no character budget and are all accepted"() {
        given:
        def values = TemplateValues.builder().textList('items', [''] * 20_000).build()

        expect:
        TemplateValueMatching.mismatch(values, [new TemplateField.ScalarList('items')]) == Optional.empty()
    }

    private static void refuseNull(TemplateValues.Builder builder, ValueKind kind) {
        try {
            kind.add(builder, 'group', null)
        } catch (NullPointerException ignored) {
            return
        }
        throw new AssertionError("A null $kind value was accepted")
    }
}
