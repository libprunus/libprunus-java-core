package org.libprunus.file

import java.nio.file.Path
import org.libprunus.file.fixture.CheckedPackage
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.OfficePackageRequestBuilder
import spock.lang.Specification
import spock.lang.TempDir

class FileContentInspectionSpec extends Specification {
    @TempDir Path directory

    def "checks the exact Office package with ordered relationships and still reports MATCH from the format inspection"() {
        given:
        byte[] bytes = CheckedPackage.bytes()
        Path file = OfficePackageFixtures.write(directory, 'letter.docx', bytes)
        def request = new OfficePackageRequestBuilder().input(file).build()
        def detector = new OfficeFileDetector(OfficeFileDetector.Kind.WORD)

        when:
        def formatResult = FileContentInspection.inspect(detector, file, new FileInspectionBudgetBuilder().build())
        def packageResult = FileContentInspection.inspectOfficePackage(request)

        then:
        verifyAll {
            formatResult == FileInspectionResult.MATCH
            packageResult instanceof OfficePackageInspection.Checked
            packageResult.relationships().findAll { it.origin() instanceof OfficePackageInspection.RelationshipOrigin.Root } ==
                    CheckedPackage.rootRelationships()
            packageResult.relationships().findAll { it.origin() instanceof OfficePackageInspection.RelationshipOrigin.Part } ==
                    CheckedPackage.mainRelationships()
            packageResult.relationships().size() == CheckedPackage.rootRelationships().size() + CheckedPackage.mainRelationships().size()
            packageResult.expandedBytes() == OfficePackageFixtures.memberBytes(bytes)
        }
    }
}
