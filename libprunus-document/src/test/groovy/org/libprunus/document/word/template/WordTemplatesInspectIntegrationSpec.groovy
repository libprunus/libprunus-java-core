package org.libprunus.document.word.template

import static org.libprunus.document.word.structure.fixture.Locations.body

import java.util.concurrent.atomic.AtomicLong
import org.libprunus.document.template.PlacedField
import org.libprunus.document.template.TemplateContract.TemplateSyntax
import org.libprunus.document.template.fixture.PlacedFieldBuilder
import org.libprunus.document.word.fixture.OpenedDocuments
import org.libprunus.document.word.fixture.PageKind
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordInspection
import org.libprunus.document.word.inspection.WordRejection
import org.libprunus.document.word.inspection.fixture.RejectedTemplates
import org.libprunus.document.word.inspection.fixture.WordRejectionFixtures
import org.libprunus.document.word.structure.WordStory
import org.libprunus.document.word.structure.fixture.Locations
import org.libprunus.document.word.structure.fixture.PagePlacement
import org.libprunus.document.word.template.fixture.EmbeddedTemplates
import spock.lang.Specification
import spock.lang.Timeout

class WordTemplatesInspectIntegrationSpec extends Specification {
    private static final long SPOOL_SLACK_BYTES = 65536L


    def 'fields are declared in order of first occurrence and a repeated name is one field'() {
        given:
        byte[] template = WordTemplateBuilder.documentOf(['Summary {{owner}} sells {{group}}', 'Again {{owner}}'])

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([
            new PlacedField.Text('owner', [body(1), body(2)]),
            new PlacedField.Text('group', [body(1)])
        ])
    }

    def 'fields in the body, a table cell, the header and the footer are all declared'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('{{title}}')
                .table([['{{place}}', 'fixed']])
                .header('{{owner}}')
                .footer('{{page}}')
                .build()

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([
            new PlacedField.Text('title', [body(1)]),
            new PlacedField.Text('place', [body(2)]),
            new PlacedField.Text('owner', [Locations.at(WordStory.HEADER_DEFAULT, 1, 1)]),
            new PlacedField.Text('page', [Locations.at(WordStory.FOOTER_DEFAULT, 1, 1)])
        ])
    }

    def 'body paragraphs and table cells are declared in document order'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('{{first}}')
                .table([['{{second}}']])
                .paragraph('{{third}}')
                .build()

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([
            new PlacedField.Text('first', [body(1)]),
            new PlacedField.Text('second', [body(2)]),
            new PlacedField.Text('third', [body(3)])
        ])
    }

    def 'a repeated part is declared with the fields of each item'() {
        given:
        byte[] template = WordTemplateBuilder.documentOf([
            '{{title}}',
            '{{#group}}',
            '{{name}} {{amount}}',
            '{{/group}}'
        ])

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([
            new PlacedField.Text('title', [body(1)]),
            new PlacedFieldBuilder()
                .name('group')
                .places([body(2)])
                .fields([new PlacedField.Text('name', [body(3)]), new PlacedField.Text('amount', [body(3)])])
                .build()
        ])
    }

    def 'two markers of one field in one paragraph are placed there twice and an escaped one is no place'() {
        given:
        byte[] template = WordTemplateBuilder.documentOf(['{{code}} and {{code}}', 'Write \\{{code}} to print the marker, then {{code}}'])

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([new PlacedField.Text('code', [body(1), body(1), body(2)])])
    }

    def 'a field is placed at the paragraph of each of its markers across the body and a table cell'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('Summary {{owner}} sells {{group}}')
                .table([['{{place}}', 'fixed {{owner}}']])
                .paragraph('Again {{owner}}')
                .build()

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([
            new PlacedField.Text('owner', [body(1), body(3), body(4)]),
            new PlacedField.Text('group', [body(1)]),
            new PlacedField.Text('place', [body(2)])
        ])
    }

    def 'a header or a footer of each kind is placed at its story and the section using it'() {
        given:
        WordTemplateBuilder builder = WordTemplateBuilder.template()
                .paragraph('one {{name}}')
                .sectionBreak()
                .paragraph('two')
        placement.add(builder, section, kind, 'Page {{name}}')

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(builder.build()), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([
            new PlacedField.Text('name', [body(1), Locations.at(placement.story(kind), section, 1)])
        ])

        where:
        [placement, kind, section] << [PagePlacement.values().toList(), PageKind.values().toList(), [1, 2]].combinations()
    }

    def 'a header shared by several sections is placed once, at the first section using it'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('one {{name}}')
                .sectionBreak()
                .paragraph('two')
                .header(1, PageKind.DEFAULT, 'Page {{name}}')
                .sharedDefaultHeader(1, 2)
                .build()

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([
            new PlacedField.Text('name', [body(1), Locations.at(WordStory.HEADER_DEFAULT, 1, 1)])
        ])
    }

    def 'a header no section uses is placed at section number zero'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('body {{name}}').unreferencedHeader('{{name}}').build()

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([
            new PlacedField.Text('name', [body(1), Locations.at(WordStory.HEADER_DEFAULT, 0, 1)])
        ])
    }

    def 'a part is placed at its start marker only and its item fields at the paragraphs inside it'() {
        given:
        byte[] template = WordTemplateBuilder.documentOf(['{{#group}}', '{{name}} {{amount}} {{name}}', '{{/group}}'])

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([
            new PlacedFieldBuilder()
                .name('group')
                .places([body(1)])
                .fields([new PlacedField.Text('name', [body(2), body(2)]), new PlacedField.Text('amount', [body(2)])])
                .build()
        ])
    }

    def 'a part used twice is placed at both start markers and its item places are merged'() {
        given:
        byte[] template = WordTemplateBuilder.documentOf(['{{#group}}', '{{name}}', '{{/group}}', 'between', '{{#group}}', '{{name}}', '{{/group}}'])

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([
            new PlacedFieldBuilder()
                .name('group')
                .places([body(1), body(5)])
                .fields([new PlacedField.Text('name', [body(2), body(6)])])
                .build()
        ])
    }

    def 'an item field and a top-level field of the same name are placed apart'() {
        given:
        byte[] template = WordTemplateBuilder.documentOf(['{{name}}', '{{#group}}', '{{name}}', '{{/group}}', '{{name}}'])

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([
            new PlacedField.Text('name', [body(1), body(5)]),
            new PlacedFieldBuilder()
                .name('group')
                .places([body(2)])
                .fields([new PlacedField.Text('name', [body(3)])])
                .build()
        ])
    }

    def 'a placeholder split across two runs is found wherever the split falls'() {
        given:
        String text = 'Hello {{name}}!'
        byte[] template = WordTemplateBuilder.template().paragraph(text.substring(0, splitAt), text.substring(splitAt)).build()

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([new PlacedField.Text('name', [body(1)])])

        where:
        splitAt << (1..14).toList()
    }

    def 'a placeholder whose every character is its own run is found'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph(*'Hello {{name}}!'.toList()).build()

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([new PlacedField.Text('name', [body(1)])])
    }

    def 'an escaped opening brace pair declares nothing'() {
        given:
        byte[] template = WordTemplateBuilder.documentOf(['Write \\{{name}} to print the marker'])

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        verifyAll {
            result instanceof WordInspection.Declared
            result.fields().isEmpty()
        }
    }

    def 'a bracket suffix places a literal field or a scalar list according to the grammar'() {
        given:
        byte[] template = WordTemplateBuilder.documentOf(['Tags {{tag[]}}'])

        when:
        def analyzed = OpenedDocuments.open(template).withCloseable { document -> WordAnalysis.of(document, syntax) }

        then:
        analyzed.placedFields() == fields

        where:
        syntax                               || fields
        TemplateSyntax.LITERAL_SUFFIX || [new PlacedField.Text('tag[]', [body(1)])]
        TemplateSyntax.SCALAR_LIST    || [new PlacedField.ScalarList('tag', [body(1)])]
    }

    def 'an input that is not accepted is rejected for the stated cause'() {
        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(rejected.bytes), rejected.limits)

        then:
        result == new WordInspection.Rejected(rejected.rejection)

        where:
        rejected << RejectedTemplates.rejected()
    }

    def 'every rejection is pinned by a rejected input or reserved for write policy, and never both'() {
        given:
        Set<WordRejection> pinned = RejectedTemplates.rejected()*.rejection.toSet()
        Set<WordRejection> writePolicy = RejectedTemplates.WRITE_POLICY_ONLY
        Set<WordRejection> allRejections = WordRejection.values().toList().toSet()

        expect:
        verifyAll {
            !pinned.isEmpty()
            !writePolicy.isEmpty()
            pinned.intersect(writePolicy).isEmpty()
            (pinned + writePolicy).size() == allRejections.size()
            pinned + writePolicy == allRejections
        }
    }

    def 'a template exactly at each limit is accepted'() {
        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(accepted.bytes), accepted.limits)

        then:
        result == new WordInspection.Declared([new PlacedField.Text('name', [body(accepted.namePlacedAtParagraph)])])

        where:
        accepted << RejectedTemplates.acceptedAtTheLimit()
    }

    @Timeout(30)
    def 'an endless input is rejected as too large after reading little more than the limit'() {
        given:
        long limit = 1000L
        AtomicLong consumed = new AtomicLong()
        InputStream endless = new InputStream() {
                    @Override
                    int read() {
                        consumed.incrementAndGet()
                        0
                    }

                    @Override
                    int read(byte[] buffer, int offset, int length) {
                        consumed.addAndGet(length)
                        length
                    }
                }

        when:
        WordInspection result = WordTemplates.inspect(endless, WordLimitsBuilder.limits(maximumTemplateBytes: limit))

        then:
        verifyAll {
            result == new WordInspection.Rejected(WordRejection.TOO_LARGE)
            consumed.get() > limit
            consumed.get() <= limit + SPOOL_SLACK_BYTES
        }
    }

    def 'a template holding an embedded package is declared and the embedding is not opened'() {
        given:
        byte[] template = EmbeddedTemplates.withWorkbook()

        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(template), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Declared([new PlacedField.Text('name', [body(1)])])
    }

    def 'the bytes of an embedded package count against the unpacked limit and the entry limit with one entry each'() {
        given:
        byte[] template = EmbeddedTemplates.withWorkbook()
        byte[] stored = WordRejectionFixtures.stored(template)
        int plainEntries = WordRejectionFixtures.partCount(RejectedTemplates.document())

        when:
        WordInspection belowUnpacked = WordTemplates.inspect(new ByteArrayInputStream(stored),
                WordLimitsBuilder.limits(maximumExpandedBytes: WordRejectionFixtures.expandedBytes(stored) - 1))
        WordInspection atUnpacked = WordTemplates.inspect(new ByteArrayInputStream(stored),
                WordLimitsBuilder.limits(maximumExpandedBytes: WordRejectionFixtures.expandedBytes(stored)))
        WordInspection belowEntries = WordTemplates.inspect(new ByteArrayInputStream(template),
                WordLimitsBuilder.limits(maximumPackageEntries: plainEntries))
        WordInspection atEntries = WordTemplates.inspect(new ByteArrayInputStream(template),
                WordLimitsBuilder.limits(maximumPackageEntries: plainEntries + 1))

        then:
        verifyAll {
            belowUnpacked == new WordInspection.Rejected(WordRejection.UNPACKED_TOO_LARGE)
            atUnpacked == new WordInspection.Declared([new PlacedField.Text('name', [body(1)])])
            belowEntries == new WordInspection.Rejected(WordRejection.TOO_MANY_PACKAGE_ENTRIES)
            atEntries == new WordInspection.Declared([new PlacedField.Text('name', [body(1)])])
        }
    }
}
