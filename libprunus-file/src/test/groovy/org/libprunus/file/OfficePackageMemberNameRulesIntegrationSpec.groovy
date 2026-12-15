package org.libprunus.file

import java.nio.file.Path
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.OfficePackageRequestBuilder
import org.libprunus.file.fixture.ZipImages
import spock.lang.Specification
import spock.lang.TempDir

class OfficePackageMemberNameRulesIntegrationSpec extends Specification {
    private static final String WORD_PART = OfficePackageFixtures.MAIN_PART

    enum Naming {
        VALID_PACKAGE,
        PERCENT_ENCODED_SLASH,
        PERCENT_ENCODED_BACKSLASH,
        PERCENT_ENCODED_UNRESERVED_LETTER,
        CASE_VARIANT_OF_ANOTHER_PART,
        CASE_VARIANT_CONTENT_TYPES_PART,
        EMPTY_DIRECTORY_ENTRY,
        CONTENT_BEARING_DIRECTORY_ENTRY,
        DIRECTORY_ENTRY_SHADOWING_A_PART,
        DIRECTORY_ENTRY_BEFORE_THE_PART_IT_SHADOWS,
        PART_NAMED_AS_DIRECTORY_BY_UNICODE_PATH,
        DIRECTORY_NAMED_AS_PART_BY_UNICODE_PATH,
        DIRECTORY_RENAMED_TO_ANOTHER_DIRECTORY_BY_UNICODE_PATH,
        DIRECTORY_RENAMED_ONTO_A_PART_BY_UNICODE_PATH
    }

    private static final Set<Naming> RAW_ENTRY_NAMINGS = EnumSet.of(Naming.DIRECTORY_ENTRY_BEFORE_THE_PART_IT_SHADOWS,
            Naming.PART_NAMED_AS_DIRECTORY_BY_UNICODE_PATH, Naming.DIRECTORY_NAMED_AS_PART_BY_UNICODE_PATH,
            Naming.DIRECTORY_RENAMED_TO_ANOTHER_DIRECTORY_BY_UNICODE_PATH, Naming.DIRECTORY_RENAMED_ONTO_A_PART_BY_UNICODE_PATH)

    @TempDir Path directory

    private static byte[] packageNamed(Naming naming) {
        def parts = OfficePackageFixtures.wordParts()
        switch (naming) {
            case Naming.VALID_PACKAGE:
                break
            case Naming.PERCENT_ENCODED_SLASH:
                parts['letters/side%2Fpart.xml'] = OfficePackageFixtures.utf8('<side/>')
                break
            case Naming.PERCENT_ENCODED_BACKSLASH:
                parts['letters/side%5Cpart.xml'] = OfficePackageFixtures.utf8('<side/>')
                break
            case Naming.PERCENT_ENCODED_UNRESERVED_LETTER:
                parts['letters/side%64.xml'] = OfficePackageFixtures.utf8('<side/>')
                break
            case Naming.CASE_VARIANT_OF_ANOTHER_PART:
                parts['letters/Main.xml'] = parts[WORD_PART]
                break
            case Naming.CASE_VARIANT_CONTENT_TYPES_PART:
                parts['[CONTENT_TYPES].XML'] = parts.remove('[Content_Types].xml')
                break
            case Naming.EMPTY_DIRECTORY_ENTRY:
                parts['drawings/'] = new byte[0]
                break
            case Naming.CONTENT_BEARING_DIRECTORY_ENTRY:
                parts['x/'] = OfficePackageFixtures.utf8('<side/>')
                break
            case Naming.DIRECTORY_ENTRY_SHADOWING_A_PART:
                parts['Letters/Main.xml/'] = new byte[0]
                break
        }
        OfficePackageFixtures.zip(parts)
    }

    private static byte[] rawEntryPackage(Naming naming) {
        def entries = ZipImages.packageEntries(OfficePackageFixtures.wordParts())
        switch (naming) {
            case Naming.DIRECTORY_ENTRY_BEFORE_THE_PART_IT_SHADOWS:
                entries.add(0, ZipImages.entry([method: ZipImages.STORED], 'Letters/Main.xml/', new byte[0]))
                break
            case Naming.PART_NAMED_AS_DIRECTORY_BY_UNICODE_PATH:
                entries << renamed('letters/plain', 'letters/plain/', new byte[0])
                break
            case Naming.DIRECTORY_NAMED_AS_PART_BY_UNICODE_PATH:
                entries << renamed('letters/plain/', 'letters/plain', new byte[0])
                break
            case Naming.DIRECTORY_RENAMED_TO_ANOTHER_DIRECTORY_BY_UNICODE_PATH:
                entries << renamed('old/', 'new/', new byte[0])
                break
            case Naming.DIRECTORY_RENAMED_ONTO_A_PART_BY_UNICODE_PATH:
                entries << renamed('old/', 'letters/main.xml/', new byte[0])
                break
        }
        ZipImages.build(entries).bytes
    }

    private static ZipImages.Entry renamed(String rawName, String effectiveName, byte[] content) {
        byte[] raw = rawName.bytes
        byte[] extra = ZipImages.unicodePath(raw, effectiveName)
        ZipImages.entry([rawName: raw, localExtra: extra, centralExtra: extra, method: ZipImages.STORED], effectiveName, content)
    }

    def "both entries refuse the same member names, the package inspection with its own reason and the format detector as a mismatch"() {
        given:
        byte[] bytes = naming in RAW_ENTRY_NAMINGS ? rawEntryPackage(naming) : packageNamed(naming)
        Path file = OfficePackageFixtures.write(directory, 'named.docx', bytes)

        when:
        def inspected = OfficePackageRequestBuilder.inspect(directory, bytes)
        def detected = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file,
                new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            OfficePackageRequestBuilder.verdict(inspected) == expectedInspection
            detected == expectedDetection
        }

        where:
        naming                                       || expectedInspection  | expectedDetection
        Naming.VALID_PACKAGE                         || 'CHECKED'           | FileInspectionResult.MATCH
        Naming.PERCENT_ENCODED_SLASH                 || 'AMBIGUOUS_MEMBER'  | FileInspectionResult.MISMATCH
        Naming.PERCENT_ENCODED_BACKSLASH             || 'AMBIGUOUS_MEMBER'  | FileInspectionResult.MISMATCH
        Naming.PERCENT_ENCODED_UNRESERVED_LETTER     || 'AMBIGUOUS_MEMBER'  | FileInspectionResult.MISMATCH
        Naming.CASE_VARIANT_OF_ANOTHER_PART          || 'AMBIGUOUS_MEMBER'  | FileInspectionResult.MISMATCH
        Naming.CASE_VARIANT_CONTENT_TYPES_PART       || 'FORMAT'            | FileInspectionResult.MISMATCH
        Naming.EMPTY_DIRECTORY_ENTRY                 || 'CHECKED'           | FileInspectionResult.MATCH
        Naming.CONTENT_BEARING_DIRECTORY_ENTRY       || 'INCONSISTENT_ENTRY'| FileInspectionResult.MISMATCH
        Naming.DIRECTORY_ENTRY_SHADOWING_A_PART      || 'INCONSISTENT_ENTRY'| FileInspectionResult.MISMATCH
        Naming.DIRECTORY_ENTRY_BEFORE_THE_PART_IT_SHADOWS || 'INCONSISTENT_ENTRY' | FileInspectionResult.MISMATCH
        Naming.PART_NAMED_AS_DIRECTORY_BY_UNICODE_PATH || 'INCONSISTENT_ENTRY' | FileInspectionResult.MISMATCH
        Naming.DIRECTORY_NAMED_AS_PART_BY_UNICODE_PATH || 'INCONSISTENT_ENTRY' | FileInspectionResult.MISMATCH
        Naming.DIRECTORY_RENAMED_TO_ANOTHER_DIRECTORY_BY_UNICODE_PATH || 'CHECKED' | FileInspectionResult.MATCH
        Naming.DIRECTORY_RENAMED_ONTO_A_PART_BY_UNICODE_PATH || 'INCONSISTENT_ENTRY' | FileInspectionResult.MISMATCH
    }
}
