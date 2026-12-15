package org.libprunus.file

import java.awt.image.BufferedImage
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import javax.imageio.ImageIO
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.OfficeFileFixtures
import org.libprunus.file.fixture.PdfFixtures
import org.libprunus.file.fixture.RefusalLog
import spock.lang.Specification
import spock.lang.TempDir

class FileContentInspectionIntegrationSpec extends Specification {
    private static final int PASSES = FileInspectionBudget.MAXIMUM_READ_PASSES

    @TempDir Path directory

    def "a valid file exactly at its expanded byte limit is inspected and charges expansion only for the bytes its format expands"() {
        given:
        byte[] bytes = validFile(format)
        Path file = Files.write(directory.resolve('sample.bin'), bytes)
        long size = Files.size(file)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(size).build()

        when:
        def result = FileContentInspection.inspect(exactDetector(format), file, budget)

        then:
        verifyAll {
            result == expected
            budget.remainingExpandedBytes() == size - expandedBytes
            budget.remainingPhysicalBytes() < PASSES * size
            Files.readAllBytes(file) == bytes
        }

        where:
        format << ExactFormat.values()
        expected = switch (format) {
            case ExactFormat.ENCRYPTED -> FileInspectionResult.ENCRYPTED
            case ExactFormat.PNG, ExactFormat.JPEG, ExactFormat.PDF, ExactFormat.TEXT, ExactFormat.JSON,
                 ExactFormat.WORD, ExactFormat.SPREADSHEET, ExactFormat.PRESENTATION -> FileInspectionResult.MATCH
        }
        expandedBytes = switch (format) {
            case ExactFormat.JSON -> validFile(format).length
            case ExactFormat.WORD -> officeContentBytes(OfficeFileFixtures.Format.WORD)
            case ExactFormat.SPREADSHEET -> officeContentBytes(OfficeFileFixtures.Format.SPREADSHEET)
            case ExactFormat.PRESENTATION -> officeContentBytes(OfficeFileFixtures.Format.PRESENTATION)
            case ExactFormat.PNG, ExactFormat.JPEG, ExactFormat.PDF, ExactFormat.TEXT, ExactFormat.ENCRYPTED -> 0
        }
    }

    def "common inspection entry maps actual JSON document expansion exhaustion to expanded size exhaustion"() {
        given:
        byte[] bytes = validFile(ExactFormat.JSON)
        Path file = Files.write(directory.resolve('sample.json'), bytes)
        long size = Files.size(file)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(size - 1).build()

        when:
        def result = FileContentInspection.inspect(new JsonFileDetector(), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.EXPANDED_TOO_LARGE
            budget.remainingExpandedBytes() == 0
            budget.remainingPhysicalBytes() == PASSES * size - (size - 1)
            Files.readAllBytes(file) == bytes
        }
    }

    def "the file entry reports expanded size, member and complexity exhaustion as distinct results"() {
        given:
        byte[] bytes = exhaustionBytes(exhaustion)
        Path file = Files.write(directory.resolve('sample.bin'), bytes)
        def budget = exhaustionBudget(exhaustion, bytes.length)

        def logs = RefusalLog.capture()

        when:
        def result = FileContentInspection.inspect(exhaustionDetector(exhaustion), file, budget)

        then:
        verifyAll {
            logs.refusals() == ["FINE File inspection refused: rule=${exhaustion.rule} stage=path".toString()]
            result == exhaustion.expected
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes() - exhaustionSpent(exhaustion, bytes.length)
            budget.depth == 0
            Files.readAllBytes(file) == bytes
        }

        cleanup:
        logs?.close()

        where:
        exhaustion << Exhaustion.values()
    }

    def "the stream entry reports expanded size and complexity exhaustion as distinct results"() {
        given:
        byte[] bytes = exhaustionBytes(exhaustion)
        def content = new ByteArrayInputStream(bytes)
        def budget = exhaustionBudget(exhaustion, bytes.length)

        def logs = RefusalLog.capture()

        when:
        def result = FileContentInspection.inspect(new JsonFileDetector(), content, budget)

        then:
        verifyAll {
            logs.refusals() == ["FINE File inspection refused: rule=${exhaustion.rule} stage=stream".toString()]
            result == exhaustion.expected
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes() - exhaustionSpent(exhaustion, bytes.length)
        }

        cleanup:
        logs?.close()

        where:
        exhaustion << [Exhaustion.EXPANDED_BYTES, Exhaustion.COMPLEXITY]
    }

    def "text and PDF stop on physical byte exhaustion and log one complexity refusal"() {
        given:
        byte[] bytes = validFile(format)
        Path file = Files.write(directory.resolve('private-inspection-sample'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()
        budget.prepareFile(bytes.length)
        budget.consumePhysicalBytes(budget.remainingPhysicalBytes())
        def logs = RefusalLog.capture()

        when:
        def result = FileContentInspection.inspect(exactDetector(format), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.TOO_COMPLEX
            budget.remainingPhysicalBytes() == 0
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(file) == bytes
            logs.refusals() == ['FINE File inspection refused: rule=complexity stage=path']
            logs.omits('private-inspection-sample')
        }

        cleanup:
        logs?.close()

        where:
        format << [ExactFormat.TEXT, ExactFormat.PDF]
    }

    def "common inspection entry preserves a genuine filesystem failure"() {
        given:
        Path missing = directory.resolve('missing.txt')
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        FileContentInspection.inspect(detector(kind), missing, budget)

        then:
        thrown(NoSuchFileException)
        verifyAll {
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            budget.remainingPhysicalBytes() == 0
            !Files.exists(missing)
        }

        where:
        kind << DetectorKind.values()
    }

    private static byte[] validFile(ExactFormat format) {
        return switch (format) {
            case ExactFormat.PNG -> image('png')
            case ExactFormat.JPEG -> image('jpeg')
            case ExactFormat.PDF -> PdfFixtures.document()
            case ExactFormat.TEXT -> 'Team minutes\nAction items: 8\n'.getBytes(StandardCharsets.UTF_8)
            case ExactFormat.JSON -> '{"name":"Sample","count":8}'.getBytes(StandardCharsets.UTF_8)
            case ExactFormat.WORD -> OfficeFileFixtures.zip(OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD))
            case ExactFormat.SPREADSHEET -> OfficeFileFixtures.zip(OfficeFileFixtures.parts(OfficeFileFixtures.Format.SPREADSHEET))
            case ExactFormat.PRESENTATION -> OfficeFileFixtures.zip(OfficeFileFixtures.parts(OfficeFileFixtures.Format.PRESENTATION))
            case ExactFormat.ENCRYPTED -> OfficeFileFixtures.compound()
        }
    }

    private static byte[] image(String format) {
        def image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, 0x426b39)
        def bytes = new ByteArrayOutputStream()
        assert ImageIO.write(image, format, bytes)
        return bytes.toByteArray()
    }

    private static int officeContentBytes(OfficeFileFixtures.Format format) {
        OfficeFileFixtures.parts(format).values()*.length.sum() as int
    }

    private static FileContentDetector exactDetector(ExactFormat format) {
        return switch (format) {
            case ExactFormat.PNG -> new ImageFileDetector(ImageFileDetector.Kind.PNG)
            case ExactFormat.JPEG -> new ImageFileDetector(ImageFileDetector.Kind.JPEG)
            case ExactFormat.PDF -> new PdfFileDetector()
            case ExactFormat.TEXT -> new TextFileDetector()
            case ExactFormat.JSON -> new JsonFileDetector()
            case ExactFormat.WORD, ExactFormat.ENCRYPTED -> new OfficeFileDetector(OfficeFileDetector.Kind.WORD)
            case ExactFormat.SPREADSHEET -> new OfficeFileDetector(OfficeFileDetector.Kind.SPREADSHEET)
            case ExactFormat.PRESENTATION -> new OfficeFileDetector(OfficeFileDetector.Kind.PRESENTATION)
        }
    }

    private static FileContentDetector detector(DetectorKind kind) {
        return switch (kind) {
            case DetectorKind.PDF -> new PdfFileDetector()
            case DetectorKind.PNG -> new ImageFileDetector(ImageFileDetector.Kind.PNG)
            case DetectorKind.JPEG -> new ImageFileDetector(ImageFileDetector.Kind.JPEG)
            case DetectorKind.TEXT -> new TextFileDetector()
            case DetectorKind.JSON -> new JsonFileDetector()
        }
    }

    private enum ExactFormat {
        PNG, JPEG, PDF, TEXT, JSON, WORD, SPREADSHEET, PRESENTATION, ENCRYPTED
    }

    private enum DetectorKind { PDF, PNG, JPEG, TEXT, JSON }

    private enum Exhaustion {
        EXPANDED_BYTES(FileInspectionResult.EXPANDED_TOO_LARGE, 'expanded-bytes'),
        MEMBERS(FileInspectionResult.TOO_MANY_MEMBERS, 'members'),
        COMPLEXITY(FileInspectionResult.TOO_COMPLEX, 'complexity')

        final FileInspectionResult expected

        final String rule

        Exhaustion(FileInspectionResult expected, String rule) {
            this.rule = rule
            this.expected = expected
        }
    }

    private static byte[] exhaustionBytes(Exhaustion exhaustion) {
        return switch (exhaustion) {
            case Exhaustion.EXPANDED_BYTES -> validFile(ExactFormat.JSON)
            case Exhaustion.MEMBERS -> validFile(ExactFormat.PNG)
            case Exhaustion.COMPLEXITY -> '[[]]'.bytes
        }
    }

    private static FileInspectionBudget exhaustionBudget(Exhaustion exhaustion, int size) {
        return switch (exhaustion) {
            case Exhaustion.EXPANDED_BYTES -> new FileInspectionBudgetBuilder().maximumExpandedBytes(size - 1).build()
            case Exhaustion.MEMBERS -> new FileInspectionBudgetBuilder().maximumMembers(1).build()
            case Exhaustion.COMPLEXITY -> new FileInspectionBudgetBuilder().jsonMaximumDepth(1).build()
        }
    }

    private static FileContentDetector exhaustionDetector(Exhaustion exhaustion) {
        return switch (exhaustion) {
            case Exhaustion.EXPANDED_BYTES, Exhaustion.COMPLEXITY -> new JsonFileDetector()
            case Exhaustion.MEMBERS -> new ImageFileDetector(ImageFileDetector.Kind.PNG)
        }
    }

    private static long exhaustionSpent(Exhaustion exhaustion, int size) {
        return switch (exhaustion) {
            case Exhaustion.EXPANDED_BYTES -> size - 1
            case Exhaustion.MEMBERS -> 0
            case Exhaustion.COMPLEXITY -> size
        }
    }
}
