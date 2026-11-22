package org.libprunus.file

import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.NestedHeaderPackages
import org.libprunus.file.fixture.OfficeFileFixtures
import spock.lang.Specification
import spock.lang.TempDir

class OfficeFileDetectorNestedHeaderIntegrationSpec extends Specification {
    private static final int BYTES_BEYOND_ANY_DESCRIPTOR = 40

    @TempDir Path directory

    def "a package carrying an unreferenced copy of #part inside another member matches"() {
        given:
        Path file = write(NestedHeaderPackages.carryingCopy(parts(), part))

        when:
        def result = inspect(file)

        then:
        result == FileInspectionResult.MATCH

        where:
        part << nestedParts()
    }

    def "a central directory pointing #part at an identical copy inside another member is a mismatch"() {
        given:
        Path file = write(NestedHeaderPackages.pointingAtCarriedCopy(parts(), part))
        byte[] original = Files.readAllBytes(file)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            budget.depth == 0
            Files.readAllBytes(file) == original
        }

        where:
        part << nestedParts()
    }

    def "bytes between the last member and the central directory are a mismatch"() {
        given:
        byte[] ordinary = OfficeFileFixtures.zip(parts())
        assert inspect(write(ordinary)) == FileInspectionResult.MATCH
        Path file = write(NestedHeaderPackages.withBytesBeforeDirectory(ordinary, new byte[BYTES_BEYOND_ANY_DESCRIPTOR]))

        when:
        def result = inspect(file)

        then:
        result == FileInspectionResult.MISMATCH
    }

    private static Map<String, byte[]> parts() {
        OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD)
    }

    private static List<String> nestedParts() {
        parts().keySet().toList()
    }

    private Path write(byte[] bytes) {
        Files.write(Files.createTempFile(directory, 'sample-nested', '.zip'), bytes)
    }

    private static FileInspectionResult inspect(Path file) {
        FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, new FileInspectionBudgetBuilder().build())
    }
}
