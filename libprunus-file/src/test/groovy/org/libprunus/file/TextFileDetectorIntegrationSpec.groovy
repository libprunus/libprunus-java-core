package org.libprunus.file

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import spock.lang.Specification
import spock.lang.TempDir

class TextFileDetectorIntegrationSpec extends Specification {
    private static final int PASSES = FileInspectionBudget.MAXIMUM_READ_PASSES

    @TempDir Path directory

    def "strict text accepts unchanged multilingual UTF8 with ordinary line endings"() {
        given:
        byte[] bytes = 'Team minutes\r\nRésumé,12\n日本語\t8\f'.getBytes(StandardCharsets.UTF_8)
        Path file = Files.write(directory.resolve('sample.csv'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new TextFileDetector(), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            budget.remainingPhysicalBytes() == (PASSES - 1) * bytes.length
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(file) == bytes
        }
    }

    def "strict text reads complete supported encoding and preserves original bytes"() {
        given:
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new TextFileDetector(), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            budget.remainingPhysicalBytes() == (PASSES - 1) * bytes.length
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(file) == bytes
        }

        where:
        bytes << [new byte[0], [239, 187, 191] as byte[],
                  ([255, 254] + '日本語\r\nSample\t8\f'.getBytes(StandardCharsets.UTF_16LE).toList()) as byte[],
                  ([254, 255] + '한국어\rSample\n'.getBytes(StandardCharsets.UTF_16BE).toList()) as byte[]]
    }

    def "strict text accepts NUL and rejects malformed or truncated Unicode without modifying the file"() {
        given:
        Path file = Files.write(directory.resolve('sample.txt'), bytes)

        when:
        def result = FileContentInspection.inspect(new TextFileDetector(), file, new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == expected
            Files.readAllBytes(file) == bytes
        }

        where:
        bytes                        || expected
        [0] as byte[]                || FileInspectionResult.MATCH
        [65, 0, 66] as byte[]        || FileInspectionResult.MATCH
        [195] as byte[]              || FileInspectionResult.MISMATCH
        [237, 160, 128] as byte[]    || FileInspectionResult.MISMATCH
        [255, 254, 0, 216] as byte[] || FileInspectionResult.MISMATCH
        [254, 255, 220, 0] as byte[] || FileInspectionResult.MISMATCH
        [255, 254, 65] as byte[]     || FileInspectionResult.MISMATCH
        [233] as byte[]              || FileInspectionResult.MISMATCH
    }

    def "strict text validates a malformed final chunk after complete bufferfuls"() {
        given:
        byte[] bytes = (('x' * 10000).bytes.toList() + [195]) as byte[]
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new TextFileDetector(), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            budget.remainingPhysicalBytes() == (PASSES - 1) * bytes.length
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(file) == bytes
        }
    }

    def "strict text read from a caller supplied stream accepts multilingual UTF8 and charges the bytes read"() {
        given:
        byte[] bytes = 'Team minutes\r\nRésumé,12\n日本語\t8\f'.getBytes(StandardCharsets.UTF_8)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new TextFileDetector(), new ByteArrayInputStream(bytes), budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes() - bytes.length
            budget.remainingPhysicalBytes() == 0
        }
    }

    def "strict text read from a caller supplied stream accepts NUL and rejects truncated UTF8 while charging the bytes read"() {
        given:
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new TextFileDetector(), new ByteArrayInputStream(bytes), budget)

        then:
        verifyAll {
            result == expected
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes() - bytes.length
            budget.remainingPhysicalBytes() == 0
        }

        where:
        bytes                        || expected
        [65, 0, 66] as byte[]        || FileInspectionResult.MATCH
        [195] as byte[]              || FileInspectionResult.MISMATCH
    }
}
