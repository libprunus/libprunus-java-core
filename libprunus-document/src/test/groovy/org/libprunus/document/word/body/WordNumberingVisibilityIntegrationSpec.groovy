package org.libprunus.document.word.body

import static org.libprunus.document.word.body.fixture.BodyPackages.containing
import static org.libprunus.document.word.body.fixture.BodyPackages.paragraph
import static org.libprunus.document.word.body.fixture.BodyPackages.run

import org.libprunus.document.word.fixture.WordLimitsBuilder
import spock.lang.Specification

class WordNumberingVisibilityIntegrationSpec extends Specification {
    private static final String NUMBERING = '''
        <w:abstractNum w:abstractNumId="0">
          <w:lvl w:ilvl="0"><w:rPr><w:vanish/></w:rPr></w:lvl>
          <w:lvl w:ilvl="1"><w:rPr><w:vanish w:val="0"/></w:rPr></w:lvl>
        </w:abstractNum>
        <w:abstractNum w:abstractNumId="1"><w:numStyleLink w:val="External"/></w:abstractNum>
        <w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num>
        <w:num w:numId="2"><w:abstractNumId w:val="1"/></w:num>
    '''
    private static final String STYLES = '''
        <w:style w:type="paragraph" w:styleId="Numbered">
          <w:pPr><w:numPr><w:numId w:val="1"/></w:numPr></w:pPr>
        </w:style>
    '''

    def 'a direct level or removed numbering overrides only that part of the inherited selection'() {
        given:
        def content = numbered('Hidden', '') +
            numbered('Visible level', '<w:ilvl w:val="1"/>') +
            numbered('Visible without numbering', '<w:numId w:val="0"/>')

        when:
        def reading = read(content)

        then:
        reading == new WordBodyReading.Read('Visible level\n\nVisible without numbering')
    }

    def 'unresolved numbering selection cannot release a partial body'() {
        given:
        def content = paragraph('Visible before selection') + numbered('Affected text', selection)

        when:
        def reading = read(content)

        then:
        reading == expected

        where:
        selection                || expected
        '<w:ilvl w:val="1"/>'    || new WordBodyReading.Read('Visible before selection\n\nAffected text')
        '<w:ilvl w:val="2"/>'    || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        '<w:numId w:val="2"/>'   || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        '<w:numId w:val="3"/>'   || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
    }

    private static WordBodyReading read(String content) {
        def source = new ByteArrayInputStream(containing(content, STYLES, NUMBERING))
        WordBodyText.read(source, WordLimitsBuilder.limits(), WordBodyLimits.builder().build())
    }

    private static String numbered(String text, String selection) {
        "<w:p><w:pPr><w:pStyle w:val='Numbered'/><w:numPr>${selection}</w:numPr></w:pPr>${run(text)}</w:p>"
    }
}
