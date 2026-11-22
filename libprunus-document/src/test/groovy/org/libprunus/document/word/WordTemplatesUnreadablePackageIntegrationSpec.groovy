package org.libprunus.document.word

import org.apache.xmlbeans.XmlException
import org.libprunus.document.word.fixture.FillRun
import org.libprunus.document.word.fixture.MalformedParts
import org.libprunus.document.word.fixture.OpenedDocuments
import org.libprunus.document.word.fixture.RejectedTemplates
import org.libprunus.document.word.fixture.WordLimitsBuilder
import spock.lang.Specification

class WordTemplatesUnreadablePackageIntegrationSpec extends Specification {

    // The part name has no leading slash: the content check passes and the package library cannot open it.
    private static byte[] unreadable() {
        OpenedDocuments.withContentTypeElement(RejectedTemplates.document(), '<Override PartName="word/x.xml" ContentType="application/xml"/>')
    }

    def 'a package that passes the content check but cannot be opened is rejected as not a Word document by inspect'() {
        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(unreadable()), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Rejected(WordRejection.NOT_A_WORD_DOCUMENT)
    }

    def 'a package that passes the content check but cannot be opened is rejected as not a Word document by fill and writes nothing'() {
        when:
        FillRun run = FillRun.of(unreadable(), [name: 'Nora'])

        then:
        verifyAll {
            run.result == new WordFill.Rejected(WordRejection.NOT_A_WORD_DOCUMENT)
            run.bytes.length == 0
        }
    }

    def 'a template whose related part is well formed is inspected and filled'() {
        when:
        WordInspection inspection = WordTemplates.inspect(new ByteArrayInputStream(MalformedParts.validTemplate(partName)), WordLimitsBuilder.limits())
        FillRun run = FillRun.of(MalformedParts.validTemplate(partName), [name: 'Nora'])

        then:
        verifyAll {
            inspection instanceof WordInspection.Declared
            run.result == new WordFill.Filled()
            run.bytes.length > 0
        }

        where:
        partName << MalformedParts.PART_NAMES
    }

    def 'a template whose related part is not well formed is rejected as not a Word document by inspect'() {
        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(MalformedParts.template(partName)), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Rejected(WordRejection.NOT_A_WORD_DOCUMENT)

        where:
        partName << MalformedParts.PART_NAMES
    }

    def 'a template whose related part is not well formed is rejected as not a Word document by fill and writes nothing'() {
        when:
        FillRun run = FillRun.of(MalformedParts.template(partName), [name: 'Nora'])

        then:
        verifyAll {
            run.result == new WordFill.Rejected(WordRejection.NOT_A_WORD_DOCUMENT)
            run.bytes.length == 0
        }

        where:
        partName << MalformedParts.PART_NAMES
    }

    def 'an illegal argument failure caused by an XML parse failure is reported as an unreadable part'() {
        expect:
        WordTemplates.unreadableXml(new IllegalArgumentException('unreadable', new XmlException('not well formed'))).isEmpty()
    }

    def 'an illegal argument failure not caused by an XML parse failure propagates unchanged'() {
        when:
        WordTemplates.unreadableXml(failure)

        then:
        IllegalArgumentException thrown = thrown()
        thrown.is(failure)

        where:
        failure << [new IllegalArgumentException('no cause'), new IllegalArgumentException('read failed', new IOException('broken'))]
    }
}
