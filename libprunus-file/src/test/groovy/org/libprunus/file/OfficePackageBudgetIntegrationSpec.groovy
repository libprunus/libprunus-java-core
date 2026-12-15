package org.libprunus.file

import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.file.fixture.FileInspectionLimitsBuilder
import org.libprunus.file.fixture.OfficeFileFixtures
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.RefusalLog
import org.libprunus.file.fixture.ZipFields
import org.libprunus.file.fixture.ZipImages
import spock.lang.Specification
import spock.lang.TempDir

class OfficePackageBudgetIntegrationSpec extends Specification {
    private static final String PRIVATE_MARKER = 'private-work-sample.docx'
    private static final String COMPLEXITY_LOG = 'FINE Office inspection refused: rule=complexity stage=package'

    @TempDir Path directory

    def "ZIP work exhaustion through the Office detector is complexity and leaves no open container"() {
        given:
        Path file = writeWordPackage()
        def budget = exhaustedWorkBudget(file, new FileInspectionLimitsBuilder().build())
        def detector = new OfficeFileDetector(OfficeFileDetector.Kind.WORD)
        def logs = RefusalLog.capture()

        when:
        def result = detector.inspect(file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.TOO_COMPLEX
            budget.depth == 0
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            logs.refusals() == [COMPLEXITY_LOG]
            logs.omits(PRIVATE_MARKER)
        }

        cleanup:
        logs?.close()
    }

    def "the Office detector logs one members refusal when #source exceeds the allowance"() {
        given:
        Path file = OfficePackageFixtures.write(directory, PRIVATE_MARKER, memberFixture(source))
        def limits = new FileInspectionLimitsBuilder().maximumMembers(2).build()
        def budget = limits.newBudget(limits.maximumExpandedBytes())
        def logs = RefusalLog.capture()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.TOO_MANY_MEMBERS
            budget.remainingMembers() == remainingMembers
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            logs.refusals() == ['FINE Office inspection refused: rule=members stage=package']
            logs.omits(PRIVATE_MARKER)
        }

        cleanup:
        logs?.close()

        where:
        source                           || remainingMembers
        MemberSource.ZIP_DECLARED_COUNT  || 2
        MemberSource.ZIP_ACTUAL_COUNT    || 2
        MemberSource.COMPOUND_DIRECTORY  || 0
    }

    private static byte[] memberFixture(MemberSource source) {
        if (source == MemberSource.COMPOUND_DIRECTORY) return OfficeFileFixtures.compound()
        def zip = ZipImages.build(ZipImages.packageEntries(OfficePackageFixtures.wordParts()))
        if (source == MemberSource.ZIP_ACTUAL_COUNT) {
            zip = ZipFields.applied(ZipFields.applied(zip, 'end', 'members', 2), 'end', 'diskMembers', 2)
        }
        zip.bytes
    }

    private enum MemberSource { ZIP_DECLARED_COUNT, ZIP_ACTUAL_COUNT, COMPOUND_DIRECTORY }

    private Path writeWordPackage() {
        OfficePackageFixtures.write(directory, PRIVATE_MARKER, OfficePackageFixtures.zip(OfficePackageFixtures.wordParts()))
    }

    private static FileInspectionBudget exhaustedWorkBudget(Path file, FileInspectionLimits limits) {
        long size = Files.size(file)
        def budget = limits.newBudget(limits.maximumExpandedBytes())
        budget.prepareFile(size)
        long work = FileInspectionBudget.MAXIMUM_READ_PASSES * size + limits.maximumMembers()
        work.times { budget.consumeWork() }
        budget
    }
}
