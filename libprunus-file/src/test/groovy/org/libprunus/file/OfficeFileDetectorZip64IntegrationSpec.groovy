package org.libprunus.file

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.OfficeFileFixtures
import spock.lang.Specification
import spock.lang.TempDir

class OfficeFileDetectorZip64IntegrationSpec extends Specification {
    @TempDir Path directory

    def 'ZIP64 Office packages use extended central sizes and offsets without trusting them for expansion'() {
        given:
        def parts = OfficeFileFixtures.parts(format, strict)
        byte[] original = OfficeFileFixtures.zip64(parts)
        Path file = directory.resolve('sample-zip64.zip')
        Files.write(file, original)
        long expanded = parts.values()*.length.sum()
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(expanded).maximumMembers(parts.size()).build()
        def detector = new OfficeFileDetector(OfficeFileDetector.Kind.valueOf(format.name()))
        int recognizedMembers = new ZipFile(file.toFile()).withCloseable { it.size() }

        when:
        def result = FileContentInspection.inspect(detector, file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            recognizedMembers == parts.size()
            budget.remainingExpandedBytes() == 0
            Files.readAllBytes(file) == original
        }

        where:
        [format, strict] << [OfficeFileFixtures.Format.values().toList(), [true, false]].combinations()
    }

    def 'ZIP64 inconsistent extended metadata is refused as a mismatch'() {
        given:
        byte[] original = OfficeFileFixtures.damagedExtended(damage)
        Path file = directory.resolve('sample-zip64-damaged.zip')
        Files.write(file, original)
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
        damage << OfficeFileFixtures.ExtendedDamage.values()
    }
}
