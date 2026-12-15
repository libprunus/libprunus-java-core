package org.libprunus.document.word.output

import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import org.apache.poi.xwpf.usermodel.XWPFDocument
import spock.lang.Specification

class WordOutputSpec extends Specification {

    private static final LocalDateTime FIXED = LocalDateTime.of(1980, 1, 1, 0, 0)

    private static byte[] written(String text) {
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        new XWPFDocument().withCloseable { XWPFDocument document ->
            document.createParagraph().createRun().setText(text)
            WordOutput.write(document, out)
        }
        out.toByteArray()
    }

    private static List<ZipEntry> entriesOf(byte[] zip) {
        List<ZipEntry> entries = []
        new ZipInputStream(new ByteArrayInputStream(zip)).withCloseable { ZipInputStream input ->
            ZipEntry entry
            while ((entry = input.nextEntry) != null) entries << entry
        }
        entries
    }

    def 'every entry of the written package carries the fixed local time and no extra time field, which holds only while the library writes through the stream it was given'() {
        when:
        List<ZipEntry> entries = entriesOf(written('Nora'))

        then:
        verifyAll {
            entries.size() > 3
            entries.every { it.timeLocal == FIXED }
            entries.every { it.extra == null }
        }
    }

    def 'the package is complete and holds what the document held'() {
        when:
        byte[] zip = written('Nora')
        XWPFDocument reread = new XWPFDocument(new ByteArrayInputStream(zip))

        then:
        reread.paragraphs*.text == ['Nora']

        cleanup:
        reread?.close()
    }

    def 'the stream the caller gave is flushed to its end and left open'() {
        given:
        boolean closed = false
        ByteArrayOutputStream sink = new ByteArrayOutputStream()
        OutputStream out = new FilterOutputStream(sink) {
            @Override
            void write(byte[] bytes, int offset, int length) {
                sink.write(bytes, offset, length)
            }

            @Override
            void close() {
                closed = true
            }
        }

        when:
        new XWPFDocument().withCloseable { XWPFDocument document ->
            document.createParagraph().createRun().setText('kept')
            WordOutput.write(document, out)
        }

        then:
        verifyAll {
            !closed
            new XWPFDocument(new ByteArrayInputStream(sink.toByteArray())).withCloseable { it.paragraphs*.text } == ['kept']
        }
    }

    def 'a body that holds no block element leaves with one empty paragraph and a body that holds one is left as it was'() {
        given:
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        XWPFDocument document = new XWPFDocument()
        if (addTable) {
            document.document.body.addNewTbl()
        }
        if (addControl) {
            document.document.body.addNewSdt()
        }

        when:
        WordOutput.write(document, out)
        XWPFDocument reread = new XWPFDocument(new ByteArrayInputStream(out.toByteArray()))

        then:
        verifyAll {
            reread.document.body.sizeOfPArray() == expectedParagraphs
            reread.document.body.sizeOfTblArray() == (addTable ? 1 : 0)
            reread.document.body.sizeOfSdtArray() == (addControl ? 1 : 0)
        }

        cleanup:
        document.close()
        reread?.close()

        where:
        addTable | addControl || expectedParagraphs
        false    | false      || 1
        true     | false      || 0
        false    | true       || 0
    }
}
