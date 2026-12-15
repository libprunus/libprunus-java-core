package org.libprunus.file

import java.awt.image.BufferedImage
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.CRC32
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.FileImageOutputStream
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.RefusalLog
import spock.lang.Specification
import spock.lang.TempDir

class ImageFileDetectorIntegrationSpec extends Specification {
    private static final int PASSES = FileInspectionBudget.MAXIMUM_READ_PASSES

    private static final int START_OF_SCAN = 0xda
    private static final int START_OF_PROGRESSIVE_FRAME = 0xc2

    @TempDir Path directory

    def "image metadata inspection accepts real JDK encoded #kind bytes without modifying them"() {
        given:
        Path file = directory.resolve('sample.image')
        String format = switch (kind) {
            case ImageFileDetector.Kind.PNG -> 'png'
            case ImageFileDetector.Kind.JPEG -> 'jpeg'
        }
        assert ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), format, file.toFile())
        byte[] before = Files.readAllBytes(file)

        when:
        def result = FileContentInspection.inspect(new ImageFileDetector(kind), file, new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            Files.readAllBytes(file) == before
        }

        where:
        kind << ImageFileDetector.Kind.values()
    }

    def "PNG metadata refuses zero dimensions even when the IHDR checksum is valid"() {
        given:
        Path file = directory.resolve('sample.png')
        assert ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), 'png', file.toFile())
        byte[] bytes = Files.readAllBytes(file)
        int dimensionOffset = switch (dimension) {
            case ZeroDimension.WIDTH -> 16
            case ZeroDimension.HEIGHT -> 20
        }
        ByteBuffer.wrap(bytes).putInt(dimensionOffset, 0)
        def checksum = new CRC32()
        checksum.update(bytes, 12, 17)
        ByteBuffer.wrap(bytes).putInt(29, (int) checksum.value)
        assert Integer.toUnsignedLong(ByteBuffer.wrap(bytes).getInt(29)) == checksum.value
        Files.write(file, bytes)

        when:
        def result = FileContentInspection.inspect(new ImageFileDetector(ImageFileDetector.Kind.PNG), file,
                new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            Files.readAllBytes(file) == bytes
        }

        where:
        dimension << ZeroDimension.values()
    }

    def "image inspection rejects a signature alone, a truncated JPEG header and text that is no image"() {
        given:
        byte[] bytes = switch (scenario) {
            case InvalidImage.SIGNATURE_ONLY -> [137, 80, 78, 71, 13, 10, 26, 10] as byte[]
            case InvalidImage.TRUNCATED_JPEG -> [255, 216, 255, 224, 0, 16, 74, 70] as byte[]
            case InvalidImage.WRONG_TYPE -> 'Team minutes'.bytes
            case InvalidImage.SHORTER_THAN_SIGNATURE -> [137, 80, 78, 71, 13, 10, 26] as byte[]
            case InvalidImage.SECOND_JPEG_SIGNATURE_BYTE_WRONG -> [255, 217, 255, 224, 0, 16, 74, 70] as byte[]
            case InvalidImage.THIRD_JPEG_SIGNATURE_BYTE_WRONG -> [255, 216, 0, 224, 0, 16, 74, 70] as byte[]
        }
        Path file = Files.write(directory.resolve('image.bin'), bytes)

        when:
        def result = FileContentInspection.inspect(new ImageFileDetector(kind), file, new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            Files.readAllBytes(file) == bytes
        }

        where:
        [kind, scenario] << [ImageFileDetector.Kind.values().toList(), InvalidImage.values().toList()].combinations()
    }

    def "image metadata rereads at the exact file limit do not spend expansion allowance"() {
        given:
        Path file = directory.resolve('sample.png')
        assert ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), 'png', file.toFile())
        byte[] bytes = Files.readAllBytes(file)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(bytes.length).build()

        when:
        def result = FileContentInspection.inspect(new ImageFileDetector(ImageFileDetector.Kind.PNG), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            budget.remainingPhysicalBytes() < (PASSES - 1) * bytes.length
            budget.remainingExpandedBytes() == bytes.length
            Files.readAllBytes(file) == bytes
        }
    }

    def "JPEG inspection accepts a legal file without a JFIF application marker"() {
        given:
        Path file = directory.resolve('sample.jpg')
        assert ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), 'jpeg', file.toFile())
        byte[] encoded = Files.readAllBytes(file)
        assert (encoded[2] & 255) == 255 && (encoded[3] & 255) == 224
        int applicationLength = ((encoded[4] & 255) << 8) | (encoded[5] & 255)
        byte[] bytes = (encoded[0..1] + encoded[(4 + applicationLength)..-1]) as byte[]
        Files.write(file, bytes)

        when:
        def result = FileContentInspection.inspect(new ImageFileDetector(ImageFileDetector.Kind.JPEG), file,
                new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            Files.readAllBytes(file) == bytes
        }
    }

    def "image structure rejects complete headers whose container ending is missing"() {
        given:
        ImageFileDetector.Kind kind = switch (scenario) {
            case TruncatedImage.PNG_HEADER, TruncatedImage.PNG_ENDING -> ImageFileDetector.Kind.PNG
            case TruncatedImage.JPEG_ENDING -> ImageFileDetector.Kind.JPEG
        }
        String format = switch (kind) {
            case ImageFileDetector.Kind.PNG -> 'png'
            case ImageFileDetector.Kind.JPEG -> 'jpeg'
        }
        Path file = directory.resolve('sample.image')
        assert ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), format, file.toFile())
        byte[] complete = Files.readAllBytes(file)
        int length = switch (scenario) {
            case TruncatedImage.PNG_HEADER -> 33
            case TruncatedImage.PNG_ENDING -> complete.length - 12
            case TruncatedImage.JPEG_ENDING -> complete.length - 2
        }
        byte[] truncated = Arrays.copyOf(complete, length)
        Files.write(file, truncated)

        when:
        def result = FileContentInspection.inspect(new ImageFileDetector(kind), file,
                new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            Files.readAllBytes(file) == truncated
        }

        where:
        scenario << TruncatedImage.values()
    }

    def "PNG structure rejects an absent data chunk a corrupted CRC an invalid header length and an out of range chunk extent"() {
        given:
        Path file = directory.resolve('sample.png')
        assert ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), 'png', file.toFile())
        byte[] complete = Files.readAllBytes(file)
        byte[] bytes = switch (scenario) {
            case InvalidPng.NO_DATA -> (complete[0..32] + complete[-12..-1]) as byte[]
            case InvalidPng.CHECKSUM -> {
                byte[] damaged = Arrays.copyOf(complete, complete.length)
                damaged[damaged.length - 1] = (byte) (damaged[damaged.length - 1] ^ 1)
                yield damaged
            }
            case InvalidPng.HEADER_LENGTH -> {
                byte[] damaged = Arrays.copyOf(complete, complete.length)
                Arrays.fill(damaged, 8, 12, (byte) 0)
                yield damaged
            }
            case InvalidPng.EXTENT -> {
                byte[] damaged = Arrays.copyOf(complete, complete.length)
                Arrays.fill(damaged, 33, 37, (byte) 255)
                yield damaged
            }
        }
        Files.write(file, bytes)

        when:
        def result = FileContentInspection.inspect(new ImageFileDetector(ImageFileDetector.Kind.PNG), file,
                new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            Files.readAllBytes(file) == bytes
        }

        where:
        scenario << InvalidPng.values()
    }

    def "image structure refuses one chunk or marker past the member limit and accepts the exact count"() {
        given:
        String format = switch (kind) {
            case ImageFileDetector.Kind.PNG -> 'png'
            case ImageFileDetector.Kind.JPEG -> 'jpeg'
        }
        Path file = directory.resolve('sample.image')
        assert ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), format, file.toFile())
        byte[] bytes = Files.readAllBytes(file)
        def budget = new FileInspectionBudgetBuilder().maximumMembers(memberLimit).build()

        when:
        def result = FileContentInspection.inspect(new ImageFileDetector(kind), file, budget)

        then:
        verifyAll {
            result == expected
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(file) == bytes
        }

        where:
        kind                         | memberLimit || expected
        ImageFileDetector.Kind.PNG   | 1           || FileInspectionResult.TOO_MANY_MEMBERS
        ImageFileDetector.Kind.PNG   | 2           || FileInspectionResult.TOO_MANY_MEMBERS
        ImageFileDetector.Kind.PNG   | 3           || FileInspectionResult.MATCH
        ImageFileDetector.Kind.JPEG  | 1           || FileInspectionResult.TOO_MANY_MEMBERS
        ImageFileDetector.Kind.JPEG  | 9           || FileInspectionResult.TOO_MANY_MEMBERS
        ImageFileDetector.Kind.JPEG  | 10          || FileInspectionResult.MATCH
    }

    def "image header decoding that runs out of physical allowance is complexity and is not read as a malformed image"() {
        given:
        String format = switch (kind) {
            case ImageFileDetector.Kind.PNG -> 'png'
            case ImageFileDetector.Kind.JPEG -> 'jpeg'
        }
        Path file = directory.resolve('sample.image')
        assert ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), format, file.toFile())
        byte[] bytes = Files.readAllBytes(file)
        def budget = new FileInspectionBudgetBuilder().build()
        budget.prepareFile(bytes.length)
        budget.consumePhysicalBytes(PASSES * bytes.length - allowance)

        def logs = RefusalLog.capture()

        when:
        def result = FileContentInspection.inspect(new ImageFileDetector(kind), file, budget)

        then:
        verifyAll {
            logs.refusals() == ['FINE File inspection refused: rule=complexity stage=path']
            result == FileInspectionResult.TOO_COMPLEX
            budget.remainingPhysicalBytes() == 0
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            budget.depth == 0
            Files.readAllBytes(file) == bytes
        }

        cleanup:
        logs?.close()

        where:
        [kind, allowance] << [ImageFileDetector.Kind.values().toList(), [9, 20, 40]].combinations()
    }

    def "JPEG structure accepts a real progressive image with multiple scans"() {
        given:
        Path file = directory.resolve('sample.jpg')
        def writer = ImageIO.getImageWritersByFormatName('jpeg').next()
        def parameters = writer.defaultWriteParam
        parameters.progressiveMode = ImageWriteParam.MODE_DEFAULT
        try {
            new FileImageOutputStream(file.toFile()).withCloseable { output ->
                writer.output = output
                writer.write(null, new IIOImage(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), null, null), parameters)
            }
        } finally {
            writer.dispose()
        }
        byte[] bytes = Files.readAllBytes(file)
        assert markerCount(bytes, START_OF_PROGRESSIVE_FRAME) == 1
        assert markerCount(bytes, START_OF_SCAN) > 1

        when:
        def result = FileContentInspection.inspect(new ImageFileDetector(ImageFileDetector.Kind.JPEG), file,
                new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            Files.readAllBytes(file) == bytes
        }
    }

    def "JPEG structure does not accept an EOI marker when no scan was present"() {
        given:
        Path file = directory.resolve('sample.jpg')
        assert ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), 'jpeg', file.toFile())
        byte[] complete = Files.readAllBytes(file)
        Integer scan = (0..<(complete.length - 1)).find { index ->
            (complete[index] & 255) == 255 && (complete[index + 1] & 255) == 218
        }
        assert scan != null && scan > 8
        byte[] bytes = (complete[0..<scan] + [255, 217]) as byte[]
        Files.write(file, bytes)

        when:
        def result = FileContentInspection.inspect(new ImageFileDetector(ImageFileDetector.Kind.JPEG), file,
                new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            Files.readAllBytes(file) == bytes
        }
    }

    private static int markerCount(byte[] bytes, int marker) {
        (0..<(bytes.length - 1)).count { index -> (bytes[index] & 255) == 255 && (bytes[index + 1] & 255) == marker }
    }

    private enum ZeroDimension { WIDTH, HEIGHT }
    private enum InvalidPng { NO_DATA, CHECKSUM, EXTENT, HEADER_LENGTH }
    private enum TruncatedImage { PNG_HEADER, PNG_ENDING, JPEG_ENDING }
    private enum InvalidImage {
        SIGNATURE_ONLY, TRUNCATED_JPEG, WRONG_TYPE, SHORTER_THAN_SIGNATURE,
        SECOND_JPEG_SIGNATURE_BYTE_WRONG, THIRD_JPEG_SIGNATURE_BYTE_WRONG
    }
}
