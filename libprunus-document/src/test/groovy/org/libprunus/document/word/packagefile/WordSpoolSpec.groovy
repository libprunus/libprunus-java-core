package org.libprunus.document.word.packagefile

import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.util.Arrays
import org.apache.poi.openxml4j.opc.PackageAccess
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.libprunus.document.word.fixture.OpenedDocuments
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.inspection.WordRejection
import org.libprunus.document.word.inspection.fixture.RejectedTemplates
import org.libprunus.file.OfficePackageRefusal
import spock.lang.Requires
import spock.lang.Specification
import spock.lang.Timeout

class WordSpoolSpec extends Specification {

    private static WordSpool spoolOf(byte[] template, PackageAccess access = PackageAccess.READ) {
        WordSpool.copyOf(new ByteArrayInputStream(template), WordLimitsBuilder.limits(), access)
    }

    def 'no more than one byte past the template limit is read from the input and the input is rejected as too large'() {
        given:
        CountingInput input = new CountingInput()

        when:
        WordSpool spool = WordSpool.copyOf(input, WordLimitsBuilder.limits(maximumTemplateBytes: 20000L), PackageAccess.READ)

        then:
        verifyAll {
            spool.content() == new WordSpool.Content.Rejected(WordRejection.TOO_LARGE)
            input.served == 20001L
        }

        cleanup:
        spool?.close()
    }

    def 'an input of exactly the template limit is not rejected as too large'() {
        given:
        byte[] document = RejectedTemplates.document()

        when:
        WordSpool spool = WordSpool.copyOf(new ByteArrayInputStream(document), WordLimitsBuilder.limits(maximumTemplateBytes: document.length), PackageAccess.READ)

        then:
        spool.content() instanceof WordSpool.Content.Accepted

        cleanup:
        spool?.close()
    }

    @Requires({ FileSystems.default.supportedFileAttributeViews().contains('posix') })
    def 'a spooled template is written into a file only its owner can read or write'() {
        given:
        byte[] document = RejectedTemplates.document()

        when:
        WordSpool spool = spoolOf(document)

        then:
        verifyAll {
            Files.getPosixFilePermissions(spool.file) == EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
            Files.readAllBytes(spool.file) == document
        }

        cleanup:
        spool?.close()
    }

    def 'a failing input is reported as the failure it raised'() {
        given:
        InputStream failing = new InputStream() {
                    @Override
                    int read() {
                        throw new IOException('broken input')
                    }
                }

        when:
        WordSpool.copyOf(failing, WordLimitsBuilder.limits(), PackageAccess.READ)

        then:
        IOException failure = thrown()
        failure.message == 'broken input'
    }

    def 'a spooled document is accepted with a package opened as asked and closing the spool deletes the file'() {
        given:
        WordSpool spool = spoolOf(RejectedTemplates.document(), access)

        when:
        WordSpool.Content content = spool.content()
        String text = new XWPFDocument(content.wordPackage()).paragraphs[0].text
        spool.close()

        then:
        verifyAll {
            content instanceof WordSpool.Content.Accepted
            text == 'Notes {{name}}'
            !Files.exists(spool.file)
        }

        where:
        access << [PackageAccess.READ, PackageAccess.READ_WRITE]
    }

    def 'a package that passes the content check but that the document library cannot read is rejected as not a Word document'() {
        given:
        WordSpool spool = spoolOf(OpenedDocuments.withContentTypeElement(RejectedTemplates.document(), '<Override PartName="word/x.xml" ContentType="application/xml"/>'))
        Path file = spool.file

        when:
        WordSpool.Content content = spool.content()
        spool.close()

        then:
        verifyAll {
            content == new WordSpool.Content.Rejected(WordRejection.NOT_A_WORD_DOCUMENT)
            !Files.exists(file)
        }
    }

    def 'a rejected spool holds no package'() {
        given:
        WordSpool spool = spoolOf('plain text'.bytes)

        expect:
        spool.content() == new WordSpool.Content.Rejected(WordRejection.NOT_A_WORD_DOCUMENT)

        cleanup:
        spool.close()
    }

    def 'a failure while the spooled file is deleted is added to the failure that caused the cleanup'() {
        given:
        Path directory = Files.createTempDirectory('word-discard')
        Path child = Files.createFile(directory.resolve('child'))
        IOException failure = new IOException('copy failed')

        when:
        WordSpool.discard(directory, failure)

        then:
        verifyAll {
            failure.message == 'copy failed'
            failure.suppressed.length == 1
            failure.suppressed[0] instanceof DirectoryNotEmptyException
        }

        cleanup:
        Files.deleteIfExists(child)
        Files.deleteIfExists(directory)
    }

    def 'a spooled file is deleted and the failure that caused the cleanup stays as it was'() {
        given:
        Path file = Files.createTempFile('word-discard', '.docx')
        IOException failure = new IOException('copy failed')

        when:
        WordSpool.discard(file, failure)

        then:
        verifyAll {
            !Files.exists(file)
            failure.suppressed.length == 0
        }
    }

    def 'closing the spool deletes the spooled file and reverts the package'() {
        given:
        WordSpool spool = spoolOf(RejectedTemplates.document(), PackageAccess.READ_WRITE)
        Path file = spool.file
        def wordPackage = spool.content().wordPackage()
        boolean hasDocumentPart = wordPackage.getPartsByName(java.util.regex.Pattern.compile('/word/document.xml')).size() == 1

        when:
        spool.close()

        then:
        verifyAll {
            hasDocumentPart
            wordPackage.isClosed()
            !Files.exists(file)
        }
    }

    def 'closing a rejected spool deletes the spooled file'() {
        given:
        WordSpool spool = spoolOf('plain text'.bytes)
        Path file = spool.file

        when:
        spool.close()

        then:
        !Files.exists(file)
    }

    @Timeout(20)
    def 'an input is copied up to the limit whatever the limit is and reported as complete only when it fits'() {
        given:
        byte[] document = RejectedTemplates.document()
        Path file = Files.createTempFile('word-copy', '.docx')

        when:
        long copied = WordSpool.copy(new ByteArrayInputStream(document), file, delta == null ? Long.MAX_VALUE : document.length + delta, { false })

        then:
        verifyAll {
            copied == (expectedComplete ? document.length : -1L)
            Files.readAllBytes(file) == Arrays.copyOf(document, document.length - shortfall)
        }

        cleanup:
        Files.deleteIfExists(file)

        where:
        delta || expectedComplete | shortfall
        null  || true             | 0
        0     || true             | 0
        -1    || false            | 1
    }

    @Timeout(20)
    def 'a limit of zero writes nothing and rejects an input that holds a byte'() {
        given:
        Path file = Files.createTempFile('word-copy', '.docx')

        when:
        long copied = WordSpool.copy(new ByteArrayInputStream([1] as byte[]), file, 0L, { false })

        then:
        verifyAll {
            copied == -1L
            Files.size(file) == 0L
        }

        cleanup:
        Files.deleteIfExists(file)
    }

    def 'every result of the content check maps to the rejection that names its cause or to none'() {
        expect:
        WordSpool.rejectionOf(result) == expected

        where:
        result                                         || expected
        OfficePackageRefusal.FORMAT                    || WordRejection.NOT_A_WORD_DOCUMENT
        OfficePackageRefusal.XML_UNREADABLE            || WordRejection.NOT_A_WORD_DOCUMENT
        OfficePackageRefusal.ENCRYPTED                 || WordRejection.ENCRYPTED
        OfficePackageRefusal.EXPANDED_BYTES            || WordRejection.UNPACKED_TOO_LARGE
        OfficePackageRefusal.MEMBERS                   || WordRejection.TOO_MANY_PACKAGE_ENTRIES
        OfficePackageRefusal.XML_STRUCTURE             || WordRejection.TOO_COMPLEX
        OfficePackageRefusal.TOO_COMPLEX               || WordRejection.TOO_COMPLEX
        OfficePackageRefusal.XML_DTD_FORBIDDEN         || WordRejection.XML_DTD_FORBIDDEN
        OfficePackageRefusal.AMBIGUOUS_MEMBER          || WordRejection.AMBIGUOUS_PACKAGE_MEMBER
        OfficePackageRefusal.RELATIONSHIPS_UNREADABLE  || WordRejection.RELATIONSHIPS_UNREADABLE
        OfficePackageRefusal.INCONSISTENT_ENTRY        || WordRejection.INCONSISTENT_PACKAGE_ENTRY
    }

    private static final class CountingInput extends InputStream {
        long served

        @Override
        int read() {
            served++
            0
        }

        @Override
        int read(byte[] buffer, int offset, int length) {
            served += length
            length
        }
    }
}
