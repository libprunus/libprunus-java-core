package org.libprunus.file

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.PdfFixtures
import spock.lang.Specification
import spock.lang.TempDir

class PdfFileDetectorIntegrationSpec extends Specification {
    private static final int PASSES = FileInspectionBudget.MAXIMUM_READ_PASSES
    private static final int FOOTER_TRAVERSALS = 2

    @TempDir Path directory

    def "PDF inspection accepts complete cross reference offsets for supported version headers"() {
        given:
        byte[] bytes = PdfFixtures.document(version)
        Path file = Files.write(directory.resolve('report.pdf'), bytes)

        when:
        def result = FileContentInspection.inspect(new PdfFileDetector(), file, new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            Files.readAllBytes(file) == bytes
        }

        where:
        version << ['1.0', '1.7', '2.0']
    }

    def "PDF inspection accepts a valid cross reference stream at its declared offset"() {
        given:
        byte[] bytes = PdfFixtures.crossReferenceStreamDocument()
        Path file = Files.write(directory.resolve('cross-reference-stream.pdf'), bytes)

        when:
        def result = FileContentInspection.inspect(new PdfFileDetector(), file,
                new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            Files.readAllBytes(file) == bytes
        }
    }

    def "PDF inspection recognizes an encrypted container without interpreting its encryption dictionary"() {
        given:
        byte[] bytes = PdfFixtures.document('1.7', PdfFixtures.Encryption.ENCRYPTED)
        Path file = Files.write(directory.resolve('report.pdf'), bytes)

        when:
        def result = FileContentInspection.inspect(new PdfFileDetector(), file, new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            Files.readAllBytes(file) == bytes
        }
    }

    def "PDF inspection refuses every malformed header, cross reference offset or footer"() {
        given:
        String prefix = '%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\n'
        String valid = prefix + 'xref\n0 1\n0000000000 65535 f \ntrailer\n<< /Size 1 >>\nstartxref\n' + prefix.length() + '\n%%EOF\n'
        String content = switch (scenario) {
            case InvalidPdf.VERSION -> valid.replace('%PDF-1.7', '%PDF-1.8')
            case InvalidPdf.OFFSET -> valid.replace('startxref\n' + prefix.length(), 'startxref\n10')
            case InvalidPdf.OVERFLOW -> valid.replace('startxref\n' + prefix.length(), 'startxref\n9223372036854775808')
            case InvalidPdf.EOF -> valid.replace('%%EOF', '%EOF')
            case InvalidPdf.TRAILING -> valid + 'unread content'
            case InvalidPdf.HEADER_ONLY -> '%PDF-1.7\n'
            case InvalidPdf.INLINE_EOF -> valid.replace('\n%%EOF', ' %%EOF')
            case InvalidPdf.INLINE_OFFSET -> valid.replace('startxref\n', 'startxref ')
            case InvalidPdf.INLINE_KEYWORD -> valid.replace('\nstartxref', ' startxref')
            case InvalidPdf.NO_DIGITS -> valid.replace('startxref\n' + prefix.length() + '\n', 'startxref\n')
            case InvalidPdf.TOO_MANY_DIGITS -> valid.replace('startxref\n' + prefix.length(), 'startxref\n' + ('1' * 20))
            case InvalidPdf.KEYWORD_MISSPELLED -> valid.replace('startxref', 'startxreg')
            case InvalidPdf.KEYWORD_GLUED -> valid.replace('\nstartxref', 'Xstartxref')
            case InvalidPdf.EOF_GLUED -> valid.replace('\n%%EOF', 'X%%EOF')
            case InvalidPdf.OFFSET_INSIDE_HEADER -> valid.replace('startxref\n' + prefix.length(), 'startxref\n5')
            case InvalidPdf.OFFSET_AT_LAST_HEADER_BYTE -> valid.replace('startxref\n' + prefix.length(), 'startxref\n8')
            case InvalidPdf.OFFSET_AT_FOOTER -> valid.replace('startxref\n' + prefix.length(), 'startxref\n99999')
            case InvalidPdf.XREF_GLUED -> valid.replace('xref\n0 1', 'xrefX0 1')
        }
        byte[] bytes = content.getBytes(StandardCharsets.ISO_8859_1)
        Path file = Files.write(directory.resolve('report.pdf'), bytes)

        when:
        def result = FileContentInspection.inspect(new PdfFileDetector(), file, new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            Files.readAllBytes(file) == bytes
        }

        where:
        scenario << InvalidPdf.values()
    }

    def "PDF inspection accepts footer keywords separated and followed by any PDF whitespace"() {
        given:
        String prefix = '%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\n'
        byte[] bytes = (prefix + 'xref\n0 1\n0000000000 65535 f \ntrailer\n<< /Size 1 >>\nstartxref' + separator + prefix.length() + separator + '%%EOF' + trailing).getBytes(StandardCharsets.ISO_8859_1)
        Path file = Files.write(directory.resolve('report.pdf'), bytes)

        when:
        def result = FileContentInspection.inspect(new PdfFileDetector(), file, new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            Files.readAllBytes(file) == bytes
        }

        where:
        separator | trailing
        '\r'      | '\r'
        '\r\n'    | '\r\n'
        '\t\n'    | ' \t\f\0\r\n'
        '\f\n'    | '\0'
        '\0\n'    | ''
        ' \n'     | '\n\n'
    }

    def "PDF inspection finds the cross reference offset across a gap wider than one footer buffer"() {
        given:
        String prefix = '%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\n'
        byte[] bytes = (prefix + 'xref\n0 1\n0000000000 65535 f \ntrailer\n<< /Size 1 >>\nstartxref\n' + ('\n' * 5000) + prefix.length() + '\n%%EOF\n').getBytes(StandardCharsets.ISO_8859_1)
        Path file = Files.write(directory.resolve('report.pdf'), bytes)

        when:
        def result = FileContentInspection.inspect(new PdfFileDetector(), file, new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            Files.readAllBytes(file) == bytes
        }
    }

    def "PDF inspection accepts a cross reference offset of as many as nineteen digits that points just past the header"() {
        given:
        byte[] bytes = ('%PDF-1.7\n1 0 obj\n<< >>\nendobj\nstartxref\n' + offset + '\n%%EOF\n').getBytes(StandardCharsets.ISO_8859_1)
        Path file = Files.write(directory.resolve('report.pdf'), bytes)

        when:
        def result = FileContentInspection.inspect(new PdfFileDetector(), file, new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            Files.readAllBytes(file) == bytes
        }

        where:
        offset << ['9', '0000000000000000009']
    }

    def "PDF footer scanning stays within fixed physical traversals on long trailing whitespace"() {
        given:
        byte[] bytes = ('%PDF-1.7\n' + (' ' * 20000)).bytes
        Path file = Files.write(directory.resolve('report.pdf'), bytes)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(5000).build()

        when:
        def result = FileContentInspection.inspect(new PdfFileDetector(), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            budget.remainingPhysicalBytes() < PASSES * bytes.length
            budget.remainingPhysicalBytes() >= (PASSES - FOOTER_TRAVERSALS) * bytes.length
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(file) == bytes
        }
    }

    private enum InvalidPdf { VERSION, OFFSET, OVERFLOW, EOF, TRAILING, HEADER_ONLY, INLINE_EOF, INLINE_OFFSET, INLINE_KEYWORD,
            NO_DIGITS, TOO_MANY_DIGITS, KEYWORD_MISSPELLED, KEYWORD_GLUED, EOF_GLUED, OFFSET_INSIDE_HEADER, OFFSET_AT_LAST_HEADER_BYTE,
            OFFSET_AT_FOOTER, XREF_GLUED }
}
