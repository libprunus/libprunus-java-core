package org.libprunus.file

import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.ImageFixtures
import org.libprunus.file.fixture.OfficeCandidateFixtures
import spock.lang.Specification
import spock.lang.TempDir

class ImageFileDetectorStructureIntegrationSpec extends Specification {
    @TempDir Path directory

    def "PNG chunk order and ending decide the verdict for #shape"() {
        given:
        byte[] bytes = ImageFixtures.png(shape)
        Path file = Files.write(directory.resolve('sample.png'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new ImageFileDetector(ImageFileDetector.Kind.PNG), file, budget)

        then:
        verifyAll {
            result == shape.expected
            budget.depth == 0
            Files.readAllBytes(file) == bytes
        }

        where:
        shape << ImageFixtures.PngShape.values().toList()
    }

    def "JPEG marker order and ending decide the verdict for #shape"() {
        given:
        byte[] bytes = ImageFixtures.jpeg(shape)
        Path file = Files.write(directory.resolve('sample.jpg'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new ImageFileDetector(ImageFileDetector.Kind.JPEG), file, budget)

        then:
        verifyAll {
            result == shape.expected
            budget.depth == 0
            Files.readAllBytes(file) == bytes
        }

        where:
        shape << ImageFixtures.JpegShape.values().toList()
    }

    def "an I/O failure while the image reader pulls the PNG header is preserved and not read as a malformed image"() {
        given:
        byte[] bytes = ImageFixtures.encoded('png')
        Path file = Files.write(directory.resolve('sample.png'), bytes)
        def failure = new IOException('The invented header read failed.')
        def boundary = OfficeCandidateFixtures.failAt(file, 8, failure)
        def budget = new FileInspectionBudgetBuilder().build()
        FileInspectionResult result = null

        when:
        result = FileContentInspection.inspect(new ImageFileDetector(ImageFileDetector.Kind.PNG), boundary.path, budget)

        then:
        def actual = thrown(IOException)
        verifyAll {
            actual.is(failure)
            result == null
            boundary.channel.failurePosition == 8
            boundary.channel.afterFailureReads == 0
            budget.depth == 0
            Files.readAllBytes(file) == bytes
        }

        cleanup:
        boundary?.channel?.close()
    }
}
