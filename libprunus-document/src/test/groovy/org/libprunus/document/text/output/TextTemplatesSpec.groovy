package org.libprunus.document.text.output

import static org.libprunus.document.template.TemplateRefusal.CONFLICTING_FIELD
import static org.libprunus.document.template.TemplateRefusal.EMPTY_NAME
import static org.libprunus.document.template.TemplateRefusal.INVALID_NAME_CHARACTER
import static org.libprunus.document.template.TemplateRefusal.MISMATCHED_PART_END
import static org.libprunus.document.template.TemplateRefusal.NAME_TOO_LONG
import static org.libprunus.document.template.TemplateRefusal.NESTED_PART
import static org.libprunus.document.template.TemplateRefusal.UNCLOSED_MARKER
import static org.libprunus.document.template.TemplateRefusal.UNCLOSED_PART
import static org.libprunus.document.template.TemplateRefusal.UNEXPECTED_PART_END
import static org.libprunus.document.template.fixture.NameLimit.LONGEST_NAME
import static org.libprunus.document.template.fixture.Positions.at
import static org.libprunus.document.template.fixture.RefusedMarkers.inOpenPart
import static org.libprunus.document.template.fixture.RefusedMarkers.named
import static org.libprunus.document.template.fixture.RefusedMarkers.unnamed

import java.nio.charset.StandardCharsets
import org.libprunus.document.template.PlacedField
import org.libprunus.document.template.TemplateContract.TemplateSyntax
import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.TemplateValueMismatch
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.fixture.ControlCharacters
import org.libprunus.document.template.fixture.PlacedFieldBuilder
import org.libprunus.document.template.fixture.RefusedMarkers
import org.libprunus.document.template.fixture.Utf8Class
import org.libprunus.document.template.fixture.ValueKind
import org.libprunus.document.text.output.fixture.LimitBoundary
import org.libprunus.document.text.output.fixture.TextFillRefusalBuilder
import org.libprunus.document.text.output.fixture.TextInspectionRefusalBuilder
import org.libprunus.document.text.output.fixture.TextLimitsFixtures
import spock.lang.Specification

class TextTemplatesSpec extends Specification {
    private static final String OVERSIZED_LITERAL = 'a long literal that exceeds the limit '
    private static final int LIMIT_BELOW_ANY_TEXT = 1
    private static final String MARKDOWN_SOURCE = '**é**'
    private static final Map<TemplateRefusal, Map<String, Object>> TEXT_REFUSALS = [
            (EMPTY_NAME)            : [template: 'label\n  {{ }}', line: 2, column: 3],
            (NAME_TOO_LONG)         : [template: 'code\n{{' + 'a' * (LONGEST_NAME + 1) + '}}', line: 2, column: 1],
            (INVALID_NAME_CHARACTER): [template: 'x {{a{b}}', line: 1, column: 3],
            (UNCLOSED_MARKER)       : [template: 'one\ntwo {{name', line: 2, column: 5],
            (UNCLOSED_PART)         : [template: 'a\n{{#batch}}\nb {{x}}', line: 2, column: 1],
            (UNEXPECTED_PART_END)   : [template: 'a {{/batch}}', line: 1, column: 3],
            (MISMATCHED_PART_END)   : [template: '{{#batch}}\n{{/row}}', line: 2, column: 1],
            (NESTED_PART)           : [template: '{{#batch}}\n {{#row}}', line: 2, column: 2],
            (CONFLICTING_FIELD)     : [template: '{{#group}}x{{/group}}\n{{group}}', line: 2, column: 1],
            (TemplateRefusal.SCALAR_LIST_IN_PART): [template: '{{#batch}}{{group[]}}{{/batch}}', line: 1, column: 11],
            (TemplateRefusal.RESERVED_LIST_SUFFIX): [template: '{{/group[]}}', line: 1, column: 1]]
    private static final Map<TemplateRefusal, Map<String, Object>> PADDED_REFUSALS = [
            (UNCLOSED_PART)      : [template: '{{#  batch  }}', line: 1, column: 1],
            (UNEXPECTED_PART_END): [template: '{{/ batch }}', line: 1, column: 1],
            (MISMATCHED_PART_END): [template: '{{# batch }}{{/  row  }}', line: 1, column: 13],
            (NESTED_PART)        : [template: '{{#  batch }}{{# row  }}', line: 1, column: 14],
            (CONFLICTING_FIELD)  : [template: '{{ group }}{{#  group  }}', line: 1, column: 12]]

    def "inspect refuses a null template"() {
        when:
        TextTemplates.inspect(null)

        then:
        IllegalArgumentException refusal = thrown()
        refusal.message == 'Every argument is required'
    }

    def "inspect declares text fields in order of first occurrence and a repeated name stays one field"() {
        when:
        def inspection = TextTemplates.inspect('{{label}} and {{code}}, {{ label }} again, then {{spare}}')

        then:
        inspection == new TextInspection.Declared([
                new PlacedField.Text('label', [at(1, 1), at(1, 25)]),
                new PlacedField.Text('code', [at(1, 15)]),
                new PlacedField.Text('spare', [at(1, 49)])])
    }

    def "inspect keeps a name opaque, dotted and spaced and accented ones included, with surrounding spaces trimmed"() {
        when:
        def inspection = TextTemplates.inspect(template)

        then:
        inspection == new TextInspection.Declared([new PlacedField.Text(name, [at(1, 1)])])

        where:
        template             || name
        '{{order.total}}'    || 'order.total'
        '{{first name}}'     || 'first name'
        '{{  code  }}'       || 'code'
        '{{Größe}}'          || 'Größe'
    }

    def "inspect declares a part with the item fields used inside it, in order"() {
        when:
        def inspection = TextTemplates.inspect('{{owner}}\n{{#batch}}\n{{details}} {{amount}} {{details}}\n{{/batch}}\n{{period}}')

        then:
        inspection == new TextInspection.Declared([
                new PlacedField.Text('owner', [at(1, 1)]),
                new PlacedFieldBuilder()
                        .name('batch')
                        .places([at(2, 1)])
                        .fields([new PlacedField.Text('details', [at(3, 1), at(3, 24)]),
                                 new PlacedField.Text('amount', [at(3, 13)])])
                        .build(),
                new PlacedField.Text('period', [at(5, 1)])])
    }

    def "inspect keeps the item fields of a part apart from the top level"() {
        when:
        def inspection = TextTemplates.inspect('{{name}} {{#batch}}{{name}}{{/batch}}')

        then:
        inspection == new TextInspection.Declared([
                new PlacedField.Text('name', [at(1, 1)]),
                new PlacedFieldBuilder()
                        .name('batch')
                        .places([at(1, 10)])
                        .fields([new PlacedField.Text('name', [at(1, 20)])])
                        .build()])
    }

    def "inspect declares a part used twice with the same item fields once"() {
        when:
        def inspection = TextTemplates.inspect('{{#batch}}{{details}}{{/batch}} {{#batch}}{{details}}{{/batch}}')

        then:
        inspection == new TextInspection.Declared([
                new PlacedFieldBuilder()
                        .name('batch')
                        .places([at(1, 1), at(1, 33)])
                        .fields([new PlacedField.Text('details', [at(1, 11), at(1, 43)])])
                        .build()])
    }

    def "inspect treats an escaped opening and a backslash before anything else as literal text"() {
        when:
        def inspection = TextTemplates.inspect(template)

        then:
        inspection == new TextInspection.Declared(fields)

        where:
        template                      || fields
        '\\{{x}}'                      || []
        '\\{{'                         || []
        'a \\{{ {{code}}'              || [new PlacedField.Text('code', [at(1, 7)])]
        'a\\b \\{x} \\'                || []
        '\\\\{{x}}'                    || []
        '\\{{#batch}}'                  || []
    }

    def "inspect of an empty template or one without markers declares nothing"() {
        when:
        def inspection = TextTemplates.inspect(template)

        then:
        inspection == new TextInspection.Declared([])

        where:
        template << ['', 'Summary notes', 'a { b } }}']
    }

    def "inspect accepts a name at the length limit and trims spaces before measuring it"() {
        when:
        def inspection = TextTemplates.inspect('{{  ' + 'a' * LONGEST_NAME + '  }}')

        then:
        inspection == new TextInspection.Declared([new PlacedField.Text('a' * LONGEST_NAME, [at(1, 1)])])
    }

    def "inspect refuses a control character in a name, DEL and the C1 range included"() {
        when:
        def inspection = TextTemplates.inspect('x {{a' + String.valueOf((char) codePoint) + 'b}}')

        then:
        inspection == new TextInspectionRefusalBuilder().reason(INVALID_NAME_CHARACTER).column(3).inspection()

        where:
        codePoint << ControlCharacters.CODE_POINTS
    }

    def "inspect refuses each fault with the reason and the 1-based line and column of the offending marker"() {
        when:
        def inspection = TextTemplates.inspect(new TextTemplate(template, syntax), TextOutputKind.PLAIN_TEXT)

        then:
        inspection == new TextInspectionRefusalBuilder().reason(refusal).marker(marker).line(line).column(column).inspection()

        where:
        refusal << TEXT_REFUSALS.keySet()
        syntax = refusal in [TemplateRefusal.SCALAR_LIST_IN_PART, TemplateRefusal.RESERVED_LIST_SUFFIX] ?
                TemplateSyntax.SCALAR_LIST : TemplateSyntax.LITERAL_SUFFIX
        template = TEXT_REFUSALS[refusal].template
        marker = RefusedMarkers.BY_REASON[refusal]
        line = TEXT_REFUSALS[refusal].line
        column = TEXT_REFUSALS[refusal].column
    }

    def "inspect names a refused marker trimmed of the spaces inside its braces"() {
        when:
        def inspection = TextTemplates.inspect(template)

        then:
        inspection == new TextInspectionRefusalBuilder().reason(refusal).marker(marker).line(line).column(column).inspection()

        where:
        refusal << PADDED_REFUSALS.keySet()
        template = PADDED_REFUSALS[refusal].template
        marker = RefusedMarkers.BY_REASON[refusal]
        line = PADDED_REFUSALS[refusal].line
        column = PADDED_REFUSALS[refusal].column
    }

    def "the faults pinned for a text template are every refusal there is"() {
        given:
        def pinned = TEXT_REFUSALS.keySet()
        def expected = TemplateRefusal.values() as Set

        expect:
        verifyAll {
            !expected.isEmpty()
            pinned.size() == expected.size()
            pinned == expected
            RefusedMarkers.BY_REASON.keySet() == expected
        }
    }

    def "inspect points an unclosed part at its opening marker, the last part opened, and not at the end of the text"() {
        when:
        def inspection = TextTemplates.inspect(template)

        then:
        inspection == new TextInspectionRefusalBuilder().reason(UNCLOSED_PART).marker(named(openPart)).line(line).inspection()

        where:
        template                                              || openPart | line
        'intro\n{{#batch}}\n{{details}}\n\nmore\ntext'        || 'batch'   | 2
        '{{#first}}x{{/first}}\nmid\n{{#second}}\ny\nend'      || 'second'  | 3
    }

    def "inspect counts a column in UTF-16 chars, so a character outside the basic plane takes two"() {
        when:
        def inspection = TextTemplates.inspect('😀{{}}')

        then:
        inspection == new TextInspectionRefusalBuilder().reason(EMPTY_NAME).column(3).inspection()
    }

    def "inspect points a conflict between a part and a text field at the later marker, the one that conflicts"() {
        when:
        def inspection = TextTemplates.inspect(template)

        then:
        inspection == new TextInspectionRefusalBuilder().reason(CONFLICTING_FIELD).marker(named('group')).line(line).column(column).inspection()

        where:
        template                              || line | column
        '{{group}}\n{{#group}}x{{/group}}'    || 2    | 1
        '{{#group}}x{{/group}}\n  {{group}}'  || 2    | 3
        '{{group}} {{#group}}x'               || 1    | 11
    }

    def "inspect declares a part used twice with the union of its item fields in order of first occurrence"() {
        when:
        def inspection = TextTemplates.inspect(
                '{{#batch}}{{details}}{{/batch}} {{#batch}}{{amount}}{{details}}{{/batch}}')

        then:
        inspection == new TextInspection.Declared([
                new PlacedFieldBuilder()
                        .name('batch')
                        .places([at(1, 1), at(1, 33)])
                        .fields([new PlacedField.Text('details', [at(1, 11), at(1, 53)]),
                                 new PlacedField.Text('amount', [at(1, 43)])])
                        .build()])
    }

    def "inspect reads the prefix of a marker through surrounding spaces and keeps only the name"() {
        when:
        def inspection = TextTemplates.inspect(template)

        then:
        inspection == new TextInspection.Declared(fields)

        where:
        template                                || fields
        '{{ # batch }}{{details}}{{ / batch }}' || [new PlacedFieldBuilder().name('batch').places([at(1, 1)]).fields([new PlacedField.Text('details', [at(1, 14)])]).build()]
        '{{#  batch  }}{{/batch}}'              || [new PlacedFieldBuilder().name('batch').places([at(1, 1)]).build()]
    }

    def "literal suffix inspection declares brackets after a name as part of an ordinary text field"() {
        when:
        def inspection = TextTemplates.inspect(new TextTemplate(template, TemplateSyntax.LITERAL_SUFFIX), TextOutputKind.PLAIN_TEXT)

        then:
        inspection == new TextInspection.Declared(fields)

        where:
        template                          || fields
        '{{group[]}}'                     || [new PlacedField.Text('group[]', [at(1, 1)])]
        '{{group []}}'                    || [new PlacedField.Text('group []', [at(1, 1)])]
        '{{ group [] }}'                  || [new PlacedField.Text('group []', [at(1, 1)])]
        '{{[]}}'                          || [new PlacedField.Text('[]', [at(1, 1)])]
        '{{#batch}}{{group[]}}{{/batch}}' || [new PlacedFieldBuilder().name('batch').places([at(1, 1)]).fields([new PlacedField.Text('group[]', [at(1, 11)])]).build()]
    }

    def "inspect declares a part and an item field of the same name as separate fields"() {
        when:
        def inspection = TextTemplates.inspect('{{#batch}}{{batch}}{{/batch}}')

        then:
        inspection == new TextInspection.Declared([
                new PlacedFieldBuilder()
                        .name('batch')
                        .places([at(1, 1)])
                        .fields([new PlacedField.Text('batch', [at(1, 11)])])
                        .build()])
    }

    def "literal suffix inspection keeps hash, slash and brackets inside or after a prefix as part of the name"() {
        when:
        def inspection = TextTemplates.inspect(new TextTemplate(template, TemplateSyntax.LITERAL_SUFFIX), TextOutputKind.PLAIN_TEXT)

        then:
        inspection == new TextInspection.Declared(fields)

        where:
        template                    || fields
        '{{a#b}}'                   || [new PlacedField.Text('a#b', [at(1, 1)])]
        '{{a/b}}'                   || [new PlacedField.Text('a/b', [at(1, 1)])]
        '{{a[]b}}'                  || [new PlacedField.Text('a[]b', [at(1, 1)])]
        '{{#group[]}}{{/group[]}}'  || [new PlacedFieldBuilder().name('group[]').places([at(1, 1)]).build()]
    }

    def "inspect keeps a non-breaking space at the edge of a name in the name"() {
        given:
        def space = String.valueOf((char) 0xA0)

        when:
        def inspection = TextTemplates.inspect('{{' + space + 'code' + space + '}}')

        then:
        inspection == new TextInspection.Declared([new PlacedField.Text(space + 'code' + space, [at(1, 1)])])
    }

    def "inspect refuses a name that is too long, brackets after it counted, before its characters"() {
        when:
        def inspection = TextTemplates.inspect(template)

        then:
        inspection == new TextInspectionRefusalBuilder().reason(NAME_TOO_LONG).inspection()

        where:
        template << ['{{' + 'a' * (LONGEST_NAME + 1) + '[]}}',
                     '{{' + 'a' * (LONGEST_NAME + 1) + '}}',
                     '{{' + String.valueOf((char) 1) + 'a' * LONGEST_NAME + '}}']
    }

    def "inspect refuses a marker with nothing but a prefix as an empty name"() {
        when:
        def inspection = TextTemplates.inspect(template)

        then:
        inspection == new TextInspectionRefusalBuilder().reason(EMPTY_NAME).inspection()

        where:
        template << ['{{ # }}', '{{ / }}']
    }

    def "inspect refuses a brace left in a name, the first closing braces ending the marker"() {
        when:
        def inspection = TextTemplates.inspect('{{a}b}}')

        then:
        inspection == new TextInspectionRefusalBuilder().reason(INVALID_NAME_CHARACTER).inspection()
    }

    def "inspect applies the length limit to the final name, without its prefix"() {
        when:
        def inspection = TextTemplates.inspect('{{#' + 'a' * LONGEST_NAME + '}}{{/' + 'a' * LONGEST_NAME + '}}')

        then:
        inspection == new TextInspection.Declared([new PlacedFieldBuilder().name('a' * LONGEST_NAME).places([at(1, 1)]).build()])
    }

    def "inspect counts each of newline, carriage return and carriage return plus newline as one line break"() {
        when:
        def inspection = TextTemplates.inspect(template)

        then:
        inspection == new TextInspectionRefusalBuilder().reason(EMPTY_NAME).line(line).column(column).inspection()

        where:
        template                  || line | column
        'a\n{{}}'                 || 2    | 1
        'a\r{{}}'                 || 2    | 1
        'a\r\n{{}}'               || 2    | 1
        'a\r\n\r\n  {{}}'         || 3    | 3
        'a\n\r{{}}'               || 3    | 1
        'a\rb\nc\r\n d {{}}'      || 4    | 4
    }

    def "inspect reports the fault earliest in the text, whether lexical or structural"() {
        when:
        def inspection = TextTemplates.inspect(template)

        then:
        inspection == new TextInspectionRefusalBuilder().reason(refusal).marker(marker).line(line).column(column).inspection()

        where:
        template                   || refusal             | marker                     | line | column
        '{{/batch}} {{}}'          || UNEXPECTED_PART_END | named('batch')             | 1    | 1
        '{{/batch}} {{#row}}'      || UNEXPECTED_PART_END | named('batch')             | 1    | 1
        '{{}} {{/batch}}'          || EMPTY_NAME          | unnamed()                  | 1    | 1
        '{{#batch}} {{#row}} {{}}' || NESTED_PART         | inOpenPart('row', 'batch') | 1    | 12
        '{{#batch}} {{}}'          || EMPTY_NAME          | unnamed()                  | 1    | 12
        '{{#batch}} {{x'           || UNCLOSED_MARKER     | unnamed()                  | 1    | 12
        '{{#a}} x {{b'             || UNCLOSED_MARKER     | unnamed()                  | 1    | 10
    }

    def "inspect places every marker of a field repeated on two lines at the line and column of its opening braces"() {
        when:
        def inspection = TextTemplates.inspect('Dear {{owner}},\nTotal {{amount}} for {{owner}}')

        then:
        inspection == new TextInspection.Declared([
                new PlacedField.Text('owner', [at(1, 6), at(2, 22)]),
                new PlacedField.Text('amount', [at(2, 7)])])
    }

    def "inspect places a field used twice on one line at each of its two columns"() {
        when:
        def inspection = TextTemplates.inspect('{{code}}{{code}}')

        then:
        inspection == new TextInspection.Declared([new PlacedField.Text('code', [at(1, 1), at(1, 9)])])
    }

    def "inspect places markers on the lines counted by each kind of line break"() {
        when:
        def inspection = TextTemplates.inspect(['Dear {{owner}},', 'Total {{amount}}', '  {{owner}}'].join(lineBreak))

        then:
        inspection == new TextInspection.Declared([
                new PlacedField.Text('owner', [at(1, 6), at(3, 3)]),
                new PlacedField.Text('amount', [at(2, 7)])])

        where:
        lineBreak << ['\n', '\r\n', '\r']
    }

    def "inspect counts the column of a marker after a surrogate pair in UTF-16 chars"() {
        when:
        def inspection = TextTemplates.inspect('é😀 {{code}}')

        then:
        inspection == new TextInspection.Declared([new PlacedField.Text('code', [at(1, 5)])])
    }

    def "inspect places a part at its start marker only and its item fields where they sit inside it"() {
        when:
        def inspection = TextTemplates.inspect('Batches:\n{{#batch}}\n- {{details}}\n{{/batch}}\nEnd')

        then:
        inspection == new TextInspection.Declared([
                new PlacedFieldBuilder()
                        .name('batch')
                        .places([at(2, 1)])
                        .fields([new PlacedField.Text('details', [at(3, 3)])])
                        .build()])
    }

    def "fill writes a value into every place its field is used, with the value used as is"() {
        when:
        def filled = TextTemplates.fill('Listed {{group}} here, {{ group }} again', values('group', 'reports'), TextLimitsFixtures.limits())

        then:
        filled == new TextFill.Filled('Listed reports here, reports again')
    }

    def "fill writes a field used on two lines and the items of a part, each in every place it is used"() {
        given:
        def template = 'Owner {{owner}}\n{{#batch}}\n- {{details}}\n{{/batch}}\nBy {{owner}}'
        def values = TemplateValues.builder()
                .text('owner', 'Nora')
                .part('batch', ['alpha', 'beta'].collect { TemplateValues.builder().text('details', it).build() })
                .build()

        when:
        def filled = TextTemplates.fill(template, values, TextLimitsFixtures.limits())

        then:
        filled == new TextFill.Filled('Owner Nora\n- alpha\n- beta\nBy Nora')
    }

    def "fill emits plain or Markdown values without scanning their contents as a template"() {
        given:
        def values = kind.add(TemplateValues.builder(), 'group', value).build()

        when:
        def filled = TextTemplates.fill('Listed {{group}} here', values, TextLimitsFixtures.limits())

        then:
        filled == new TextFill.Filled('Listed ' + (kind == ValueKind.TEXT ? value : visible) + ' here')

        where:
        [kind, sample] << [ValueKind.values().toList(), [
                ['{{group}}', '{{group}}'], ['\\{{x}}', '{{x}}'], ['**bold** _it_', 'bold it'],
                ['# Title\n- one\n- two', 'Title\n\none\ntwo'], ['notes\\reports', 'notes\\reports'],
                ['', ''], ['a\r\nb', 'a b']]].combinations()
        value = sample[0]
        visible = sample[1]
    }

    def "fill resolves an escaped opening to literal braces and keeps a backslash before anything else"() {
        when:
        def filled = TextTemplates.fill('Use \\{{group}} for {{group}}, path a\\b', values('group', 'reports'), TextLimitsFixtures.limits())

        then:
        filled == new TextFill.Filled('Use {{group}} for reports, path a\\b')
    }

    def "fill of a template with no fields and no values is the template with its escapes resolved"() {
        expect:
        TextTemplates.fill(template, TemplateValues.builder().build(), TextLimitsFixtures.limits()) == new TextFill.Filled(expected)

        where:
        template              || expected
        ''                    || ''
        'Summary notes'       || 'Summary notes'
        'braces \\{{ here'    || 'braces {{ here'
        '\\\\{{x}}'          || '\\{{x}}'
        'a \\{{#batch}} b'    || 'a {{#batch}} b'
    }

    def "fill repeats a part once per item with the item's own values"() {
        given:
        def values = TemplateValues.builder()
                .text('owner', 'Nora')
                .part('batch', itemValues.collect { TemplateValues.builder().text('details', it).text('amount', '1').build() })
                .build()

        when:
        def filled = TextTemplates.fill('Owner {{owner}}: {{#batch}}[{{details}}/{{amount}}]{{/batch}}', values, TextLimitsFixtures.limits())

        then:
        filled == new TextFill.Filled(expected)

        where:
        itemValues              || expected
        ['alpha']               || 'Owner Nora: [alpha/1]'
        ['alpha', 'beta']       || 'Owner Nora: [alpha/1][beta/1]'
        ['beta', 'alpha', 'beta'] || 'Owner Nora: [beta/1][alpha/1][beta/1]'
    }

    def "fill gives a part item its own value for a name the top level also uses"() {
        given:
        def values = TemplateValues.builder()
                .text('name', 'Nora')
                .part('batch', [TemplateValues.builder().text('name', 'alpha').build(),
                                TemplateValues.builder().text('name', 'beta').build()])
                .build()

        when:
        def filled = TextTemplates.fill('Summary {{name}}:\n{{#batch}}\n{{name}}\n{{/batch}}\nEnd', values, TextLimitsFixtures.limits())

        then:
        filled == new TextFill.Filled('Summary Nora:\nalpha\nbeta\nEnd')
    }

    def "fill removes a line that holds only a part marker together with its line break"() {
        given:
        def values = TemplateValues.builder()
                .part('batch', itemValues.collect { TemplateValues.builder().text('details', it).build() })
                .build()

        when:
        def filled = TextTemplates.fill(template, values, TextLimitsFixtures.limits())

        then:
        filled == new TextFill.Filled(expected)

        where:
        itemValues        | template                                              || expected
        ['alpha', 'beta'] | 'Batches:\n{{#batch}}\n- {{details}}\n{{/batch}}\nEnd' || 'Batches:\n- alpha\n- beta\nEnd'
        ['alpha']         | '{{#batch}}\n- {{details}}\n{{/batch}}\nEnd'          || '- alpha\nEnd'
        ['alpha', 'beta'] | 'Batches:\n{{#batch}}\n- {{details}}\n- ok\n{{/batch}}\nEnd' || 'Batches:\n- alpha\n- ok\n- beta\n- ok\nEnd'
    }

    def "fill keeps the text around a part marker that shares its line with other text"() {
        given:
        def values = TemplateValues.builder()
                .part('batch', ['alpha', 'beta'].collect { TemplateValues.builder().text('details', it).build() })
                .build()

        when:
        def filled = TextTemplates.fill('Batches: {{#batch}}{{details}}, {{/batch}}end', values, TextLimitsFixtures.limits())

        then:
        filled == new TextFill.Filled('Batches: alpha, beta, end')
    }

    def "fill removes the whole line of a part marker that has only spaces or tabs besides it, indentation included"() {
        given:
        def values = TemplateValues.builder()
                .part('batch', ['alpha', 'beta'].collect { TemplateValues.builder().text('details', it).build() })
                .build()

        when:
        def filled = TextTemplates.fill(template, values, TextLimitsFixtures.limits())

        then:
        filled == new TextFill.Filled('Batches:\n- alpha\n- beta\nEnd')

        where:
        template << ['Batches:\n  {{#batch}}\n- {{details}}\n\t{{/batch}}\nEnd',
                     'Batches:\n {{#batch}} \n- {{details}}\n {{/batch}}\t\nEnd']
    }

    def "fill treats each kind of line break as a line break for the standalone rule and keeps the breaks in the content"() {
        given:
        def values = TemplateValues.builder()
                .part('batch', ['alpha', 'beta'].collect { TemplateValues.builder().text('details', it).build() })
                .build()
        def template = ['Batches:', '{{#batch}}', '- {{details}}', '{{/batch}}', 'End'].join(lineBreak)

        when:
        def filled = TextTemplates.fill(template, values, TextLimitsFixtures.limits())

        then:
        filled == new TextFill.Filled(['Batches:', '- alpha', '- beta', 'End'].join(lineBreak))

        where:
        lineBreak << ['\n', '\r\n', '\r']
    }

    def "fill removes a standalone closing marker on the last line, which has no line break, and keeps the break before it"() {
        given:
        def values = TemplateValues.builder()
                .part('batch', itemValues.collect { TemplateValues.builder().text('details', it).build() })
                .build()

        when:
        def filled = TextTemplates.fill('a\n{{#batch}}\n- {{details}}\n  {{/batch}}', values, TextLimitsFixtures.limits())

        then:
        filled == new TextFill.Filled(expected)

        where:
        itemValues        || expected
        ['alpha', 'beta'] || 'a\n- alpha\n- beta\n'
        []               || 'a\n'
    }

    def "fill with no items removes the part, its marker lines and its content, and nothing else"() {
        given:
        def values = TemplateValues.builder().part('batch', []).build()

        when:
        def filled = TextTemplates.fill(template, values, TextLimitsFixtures.limits())

        then:
        filled == new TextFill.Filled(expected)

        where:
        template                                              || expected
        'Batches:\n{{#batch}}\n- {{details}}\n{{/batch}}\nEnd' || 'Batches:\nEnd'
        'Batches: {{#batch}}{{details}}, {{/batch}}end'        || 'Batches: end'
    }

    def "fill treats brackets after a name as an ordinary text field"() {
        when:
        def result = TextTemplates.fill('Listed {{group[]}} here',
                values('group[]', 'reports'), TextLimitsFixtures.limits())

        then:
        result == new TextFill.Filled('Listed reports here')
    }

    def "fill returns the reason, the marker names and the position for a template that refuses"() {
        when:
        def result = TextTemplates.prepareFill(new TextTemplate(template, syntax),
                TemplateValues.builder().build(), TextLimitsFixtures.limits(), TextOutputKind.PLAIN_TEXT).failure()

        then:
        result == new TextFillRefusalBuilder().reason(refusal).marker(marker).line(line).column(column).fill()

        where:
        refusal << TEXT_REFUSALS.keySet()
        syntax = refusal in [TemplateRefusal.SCALAR_LIST_IN_PART, TemplateRefusal.RESERVED_LIST_SUFFIX] ?
                TemplateSyntax.SCALAR_LIST : TemplateSyntax.LITERAL_SUFFIX
        template = TEXT_REFUSALS[refusal].template
        marker = RefusedMarkers.BY_REASON[refusal]
        line = TEXT_REFUSALS[refusal].line
        column = TEXT_REFUSALS[refusal].column
    }

    def "fill names a refused marker trimmed of the spaces inside its braces"() {
        when:
        def result = TextTemplates.fill(template, TemplateValues.builder().build(), TextLimitsFixtures.limits())

        then:
        result == new TextFillRefusalBuilder().reason(refusal).marker(marker).line(line).column(column).fill()

        where:
        refusal << PADDED_REFUSALS.keySet()
        template = PADDED_REFUSALS[refusal].template
        marker = RefusedMarkers.BY_REASON[refusal]
        line = PADDED_REFUSALS[refusal].line
        column = PADDED_REFUSALS[refusal].column
    }

    def "fill reports an unclosed marker inside an open part as that fault and not as an unclosed part"() {
        when:
        def result = TextTemplates.fill('{{#a}} x {{b', TemplateValues.builder().build(), TextLimitsFixtures.limits())

        then:
        result == new TextFillRefusalBuilder().reason(TemplateRefusal.UNCLOSED_MARKER).column(10).fill()
    }

    def "fill returns the mismatching value with its reason and its display path"() {
        when:
        def result = TextTemplates.fill(template, values, TextLimitsFixtures.limits())

        then:
        verifyAll(result) {
            it instanceof TextFill.Unfilled
            it.reason() == reason
            it.value() == offender
        }

        where:
        template                          | values                                                                      || reason                                 | offender
        '{{label}} {{code}}'              | TemplateValues.builder().text('label', 'x').build()                         || TemplateValueMismatch.MISSING_VALUE    | 'code'
        '{{label}}'                       | TemplateValues.builder().text('label', 'x').text('spare', 'y').build()     || TemplateValueMismatch.UNDECLARED_VALUE | 'spare'
        '{{label}}'                       | TemplateValues.builder().part('label', []).build()                          || TemplateValueMismatch.WRONG_KIND       | 'label'
        '{{#batch}}{{details}}{{/batch}}' | TemplateValues.builder().text('batch', 'x').build()                         || TemplateValueMismatch.WRONG_KIND       | 'batch'
        '{{#batch}}{{details}}{{/batch}}' | TemplateValues.builder().build()                                            || TemplateValueMismatch.MISSING_VALUE    | 'batch'
        '{{#batch}}{{details}}{{/batch}}' | TemplateValues.builder().part('batch', [
                TemplateValues.builder().text('details', 'alpha').build(),
                TemplateValues.builder().build()]).build()                                                              || TemplateValueMismatch.MISSING_VALUE    | 'batch[1].details'
        '{{#batch}}{{details}}{{/batch}}' | TemplateValues.builder().part('batch', [
                TemplateValues.builder().text('details', 'alpha').text('colour', 'r').build()]).build()                  || TemplateValueMismatch.UNDECLARED_VALUE | 'batch[0].colour'
        '{{#batch}}{{details}}{{/batch}}' | TemplateValues.builder().part('batch', [
                TemplateValues.builder().part('details', []).build()]).build()                                          || TemplateValueMismatch.WRONG_KIND       | 'batch[0].details'
    }

    def "fill reports the first failure in declaration order, then item order, when several values fail"() {
        when:
        def result = TextTemplates.fill(template, values, TextLimitsFixtures.limits())

        then:
        verifyAll(result) {
            it instanceof TextFill.Unfilled
            it.reason() == reason
            it.value() == offender
        }

        where:
        template                                    | values                                                              || reason                              | offender
        '{{label}} {{code}}'                        | TemplateValues.builder().part('label', []).build()                  || TemplateValueMismatch.MISSING_VALUE | 'code'
        '{{label}} {{code}}'                        | TemplateValues.builder().text('label', 'x').text('spare', 'y').build() || TemplateValueMismatch.MISSING_VALUE | 'code'
        '{{label}} {{#batch}}{{details}}{{/batch}}' | TemplateValues.builder().text('label', 'x').part('batch', [
                TemplateValues.builder().text('details', 'a').build(),
                TemplateValues.builder().build(),
                TemplateValues.builder().text('colour', 'r').build()]).build()                                          || TemplateValueMismatch.MISSING_VALUE | 'batch[1].details'
        '{{#batch}}{{details}}{{/batch}} {{label}}' | TemplateValues.builder().part('batch', [
                TemplateValues.builder().build()]).build()                                                              || TemplateValueMismatch.MISSING_VALUE | 'batch[0].details'
    }

    def "fill of a value of each byte class is filled at the limit and too large with the limit one byte short"() {
        given:
        def size = utf8Bytes('x') + byteClass.countedBytes()

        when:
        def result = TextTemplates.fill('x{{v}}', values('v', byteClass.sample), TextLimitsFixtures.limits(size + boundary.offset))

        then:
        result == expected

        where:
        [byteClass, boundary] << [Utf8Class.values().toList(), LimitBoundary.values().toList()].combinations()
        expected = byteClass.wellFormed ? boundary.expected('x' + byteClass.sample) : new TextFill.InvalidUnicode()
    }

    def "fill of a literal of each byte class is filled at the limit and too large with the limit one byte short"() {
        given:
        def size = utf8Bytes('x') + byteClass.countedBytes()

        when:
        def result = TextTemplates.fill('x' + byteClass.sample, TemplateValues.builder().build(), TextLimitsFixtures.limits(size + boundary.offset))

        then:
        result == expected

        where:
        [byteClass, boundary] << [Utf8Class.values().toList(), LimitBoundary.values().toList()].combinations()
        expected = byteClass.wellFormed ? boundary.expected('x' + byteClass.sample) : new TextFill.InvalidUnicode()
    }

    def "fill counts the emitted text of a plain or Markdown value, filled at the limit and too large with the limit one byte short"() {
        given:
        def markdown = MARKDOWN_SOURCE
        def values = kind.add(TemplateValues.builder(), 'v', markdown).build()

        when:
        def result = TextTemplates.fill('{{v}}', values, TextLimitsFixtures.limits(utf8Bytes(visible) + boundary.offset))

        then:
        result == expected

        where:
        [kind, boundary] << [ValueKind.values().toList(), LimitBoundary.values().toList()].combinations()
        visible = kind == ValueKind.TEXT ? MARKDOWN_SOURCE : 'é'
        expected = boundary.expected(visible)
    }

    def "fill counts a high surrogate ending one value and a low surrogate starting the next as one four-byte scalar"() {
        given:
        def values = TemplateValues.builder()
                .text('high', Utf8Class.LONE_HIGH_SURROGATE.sample)
                .text('low', Utf8Class.LONE_LOW_SURROGATE.sample)
                .build()
        def size = utf8Bytes('😀')

        when:
        def result = TextTemplates.fill('{{high}}{{low}}', values, TextLimitsFixtures.limits(size + boundary.offset))

        then:
        result == expected

        where:
        boundary << LimitBoundary.values().toList()
        expected = boundary.expected(Utf8Class.LONE_HIGH_SURROGATE.sample + Utf8Class.LONE_LOW_SURROGATE.sample)
    }

    def "fill of a part whose items total the limit is filled and with the limit one byte short the last item pushes it over"() {
        given:
        def items = ['ab', 'cd', 'ef']
        def values = TemplateValues.builder()
                .part('batch', items.collect { TemplateValues.builder().text('details', it).build() })
                .build()
        def size = items.sum { utf8Bytes('[' + it + ']') }

        when:
        def result = TextTemplates.fill('{{#batch}}[{{details}}]{{/batch}}', values, TextLimitsFixtures.limits(size + boundary.offset))

        then:
        result == expected

        where:
        boundary << LimitBoundary.values().toList()
        expected = boundary.expected('[ab][cd][ef]')
    }

    def "fill returns a template refusal and not too large when the template refuses and the text would be too large"() {
        when:
        def result = TextTemplates.fill(OVERSIZED_LITERAL + '{{x', TemplateValues.builder().build(), TextLimitsFixtures.limits(LIMIT_BELOW_ANY_TEXT))

        then:
        result == new TextFillRefusalBuilder().reason(TemplateRefusal.UNCLOSED_MARKER).column(OVERSIZED_LITERAL.length() + 1).fill()
    }

    def "fill returns a value mismatch and not too large when the values mismatch and the text would be too large"() {
        when:
        def result = TextTemplates.fill(OVERSIZED_LITERAL + '{{x}}', TemplateValues.builder().build(), TextLimitsFixtures.limits(LIMIT_BELOW_ANY_TEXT))

        then:
        verifyAll(result) {
            it instanceof TextFill.Unfilled
            it.reason() == TemplateValueMismatch.MISSING_VALUE
            it.value() == 'x'
        }
    }

    def "fill refuses a null template, null values or null limits"() {
        when:
        TextTemplates.fill(template, values, limits)

        then:
        IllegalArgumentException refusal = thrown()
        refusal.message == 'Every argument is required'

        where:
        template | values                            | limits
        null     | TemplateValues.builder().build()  | TextLimitsFixtures.limits()
        'text'   | null                              | TextLimitsFixtures.limits()
        'text'   | TemplateValues.builder().build()  | null
    }

    private static int utf8Bytes(String text) {
        text.getBytes(StandardCharsets.UTF_8).length
    }

    private static TemplateValues values(String name, String text) {
        TemplateValues.builder().text(name, text).build()
    }
}
