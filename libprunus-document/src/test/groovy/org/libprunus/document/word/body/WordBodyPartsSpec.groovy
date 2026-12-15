package org.libprunus.document.word.body

import static org.libprunus.document.word.body.fixture.BodyPackages.containing
import static org.libprunus.document.word.body.fixture.BodyPackages.paragraph
import static org.libprunus.document.word.fixture.MalformedParts.replacing
import static org.libprunus.document.word.fixture.OpenedDocuments.WORD_NAMESPACE

import org.libprunus.document.word.WordDocuments
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.inspection.WordRejection
import spock.lang.Specification

class WordBodyPartsSpec extends Specification {
    private static final String MAIN = 'word/document.xml'
    private static final String STYLES = 'word/styles.xml'
    private static final String CONTENT = paragraph('Visible record')

    def 'only a unique main-document body is eligible for extraction'() {
        given:
        def source = "<w:document xmlns:w='${WORD_NAMESPACE}' xmlns:sample='urn:sample'>${body}</w:document>"
        def template = replacing(containing(CONTENT), MAIN, source)

        when:
        def result = read(template)

        then:
        result == expected

        where:
        body                                                           || expected
        '<sample:body/>' + "<w:body>${CONTENT}</w:body>"                || new WordBodyReading.Read('Visible record')
        '<sample:body/>'                                               || new WordBodyReading.Refused(WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE)
        "<w:body>${CONTENT}</w:body><w:body/>"                          || new WordBodyReading.Refused(WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE)
        '<w:background/>'                                              || new WordBodyReading.Refused(WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE)
    }

    def 'an unreadable or wrongly named styles root suppresses the entire body result'() {
        given:
        String originalStyles = '<w:style w:type="paragraph" w:styleId="Plain"/>'
        def template = replacing(containing(CONTENT, originalStyles), STYLES, styles)

        when:
        def result = read(template)

        then:
        result == expected

        where:
        styles                                              || expected
        "<w:styles xmlns:w='${WORD_NAMESPACE}'/>"             || new WordBodyReading.Read('Visible record')
        "<w:numbering xmlns:w='${WORD_NAMESPACE}'/>"          || new WordBodyReading.Rejected(WordRejection.NOT_A_WORD_DOCUMENT)
        "<w:styles xmlns:w='${WORD_NAMESPACE}'>"              || new WordBodyReading.Rejected(WordRejection.NOT_A_WORD_DOCUMENT)
        '<sample:styles xmlns:sample="urn:sample"/>'         || new WordBodyReading.Rejected(WordRejection.NOT_A_WORD_DOCUMENT)
    }

    private static WordBodyReading read(byte[] template) {
        WordBodyText.read(new ByteArrayInputStream(template), WordLimitsBuilder.limits(), WordBodyLimits.builder().build())
    }
}
