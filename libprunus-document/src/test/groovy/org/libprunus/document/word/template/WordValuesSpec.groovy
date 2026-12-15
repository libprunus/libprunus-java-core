package org.libprunus.document.word.template

import static org.libprunus.document.word.fixture.OpenedDocuments.open

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.syntax.TemplateField
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.packagefile.WordExpansionBudget
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.Specification

class WordValuesSpec extends Specification {

    private final XWPFDocument document = open(WordTemplateBuilder.template().paragraph('x').build())

    def cleanup() {
        document.close()
    }

    private WordValues.Prepared prepare(List<TemplateField> fields, TemplateValues values, Map<String, Object> limits = [:]) {
        def selected = WordLimitsBuilder.limits(limits)
        def budget = new WordExpansionBudget(selected.maximumExpansionUnits(), selected.maximumExpansionUtf8Bytes())
        WordValues.prepare(fields, values, document, selected, budget, Long.MAX_VALUE)
    }

    private static TemplateValues item(String name, String text) {
        TemplateValues.builder().text(name, text).build()
    }

    def 'part items count against the item limit and text values do not'() {
        expect:
        WordValues.partOverItemLimit(occurrences, values, limit).isEmpty()

        where:
        occurrences            | values                                                                                      | limit
        occurrences()          | TemplateValues.builder().text('a', 'x').markdown('b', 'y').build()                          | 0
        occurrences('p')       | TemplateValues.builder().part('p', [item('n', 'x')] * 2).build()                             | 2
        occurrences('p', 'q')  | TemplateValues.builder().part('p', [item('n', 'x')]).part('q', [item('n', 'y')] * 2).build() | 3
    }

    def 'the part occurrence whose items first take the total past the limit is named in document order'() {
        expect:
        WordValues.partOverItemLimit(
                occurrences('p', 'q'),
                TemplateValues.builder().text('t', 'x').part('p', [item('n', 'x')] * 2).part('q', [item('n', 'y')] * 2).build(),
                3).get().name() == 'q'
    }

    def 'a part repeated in the template counts its items once per occurrence'() {
        given:
        TemplateValues values = TemplateValues.builder().part('p', [item('n', 'x')] * 2).build()

        expect:
        WordValues.partOverItemLimit(occurrences('p', 'p'), values, 3).get().name() == 'p'
        WordValues.partOverItemLimit(occurrences('p', 'p'), values, 4).isEmpty()
    }

    def 'a value that holds a character Word cannot store is unready naming the value, part items by path'() {
        when:
        WordValues.Prepared prepared = prepare(fields, values)

        then:
        prepared == new WordValues.Unready(WordValueRefusal.UNSTORABLE_CHARACTER, path)

        where:
        fields                                                           | values                                                                                              || path
        [new TemplateField.Text('note')]                                 | TemplateValues.builder().text('note', 'a\u0000b').build()                                           || ValuePosition.ROOT.member('note')
        [new TemplateField.Text('note')]                                 | TemplateValues.builder().markdown('note', 'a\uFFFEb').build()                                       || ValuePosition.ROOT.member('note')
        [new TemplateField.Part('x', [new TemplateField.Text('label')])] | TemplateValues.builder().part('x', [item('label', 'ok'), item('label', '\u0002')]).build()          || ValuePosition.ROOT.member('x').index(1).member('label')
    }

    def 'the first offending value in declaration order then item order is the one named'() {
        when:
        WordValues.Prepared prepared = prepare(
                [new TemplateField.Text('first'), new TemplateField.Part('second', [new TemplateField.Text('a')]), new TemplateField.Text('third')],
                TemplateValues.builder().text('third', 'x' * 30).part('second', [item('a', 'ok'), item('a', 'x' * 30), item('a', 'x' * 40)]).text('first', 'ok').build(),
                [maximumValueCharacters: 20])

        then:
        prepared == new WordValues.Unready(WordValueRefusal.VALUE_TOO_LONG, ValuePosition.ROOT.member('second').index(1).member('a'))
    }

    def 'a block Markdown list item is refused at its original index'() {
        when:
        def result = prepare([new TemplateField.ScalarList('notes')],
                TemplateValues.builder().markdownList('notes', ['inline', '# heading']).build())

        then:
        result == new WordValues.Unready(WordValueRefusal.LIST_ITEM_HAS_BLOCKS, ValuePosition.ROOT.member('notes').index(1))
    }

    def 'a character Word cannot store is refused before the length limit is judged'() {
        when:
        WordValues.Prepared prepared = prepare([new TemplateField.Text('note')], TemplateValues.builder().text('note', 'x' * 30 + '\u0000').build(), [maximumValueCharacters: 20])

        then:
        prepared == new WordValues.Unready(WordValueRefusal.UNSTORABLE_CHARACTER, ValuePosition.ROOT.member('note'))
    }

    def 'a Markdown value over the length limit or the nesting limit is unready with its reason'() {
        when:
        WordValues.Prepared prepared = prepare([new TemplateField.Text('note')], TemplateValues.builder().markdown('note', markdown).build(), [maximumValueCharacters: 20, maximumNesting: 1])

        then:
        prepared == new WordValues.Unready(reason, ValuePosition.ROOT.member('note'))

        where:
        markdown                  || reason
        'x' * 21                  || WordValueRefusal.VALUE_TOO_LONG
        '> > deep'                || WordValueRefusal.NESTING_TOO_DEEP
    }

    def 'values of every kind within the limits are prepared by name and the Markdown values that hold blocks are listed in order'() {
        when:
        WordValues.Prepared prepared = prepare(
                [new TemplateField.Text('title'), new TemplateField.Text('note'), new TemplateField.Part('group', [new TemplateField.Text('name'), new TemplateField.Text('story')])],
                TemplateValues.builder()
                        .text('title', 'Summary')
                        .markdown('note', '# Heading')
                        .part('group', [
                            TemplateValues.builder().text('name', 'Nora').markdown('story', 'plain *words*').build(),
                            TemplateValues.builder().text('name', 'Rita').markdown('story', '- a\n- b').build()
                        ])
                        .build())

        then:
        prepared instanceof WordValues.Ready
        WordValues values = prepared.values()
        verifyAll {
            values.inline('title') == new WordValues.Plain('Summary')
            values.inline('note') instanceof WordValues.Parsed
            values.part('group').size() == 2
            values.part('group')[0].inline('name') == new WordValues.Plain('Nora')
            values.part('group')[1].inline('story').position() == ValuePosition.ROOT.member('group').index(1).member('story')
            prepared.blockPositions() == [ValuePosition.ROOT.member('note'), ValuePosition.ROOT.member('group').index(1).member('story')]
        }
    }

    private static List<WordAnalysis.Part> occurrences(String... names) {
        names.collect { WordPartsFixture.nameOnlyPart(it) }
    }
}
