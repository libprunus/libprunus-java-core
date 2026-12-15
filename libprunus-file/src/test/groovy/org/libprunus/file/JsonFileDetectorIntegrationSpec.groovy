package org.libprunus.file

import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.FileSystem
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.spi.FileSystemProvider
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.PrefixThenFailureChannel
import org.libprunus.file.fixture.RefusalLog
import spock.lang.Specification
import spock.lang.TempDir
import tools.jackson.core.StreamReadConstraints

class JsonFileDetectorIntegrationSpec extends Specification {
    private static final int PASSES = FileInspectionBudget.MAXIMUM_READ_PASSES

    @TempDir Path directory

    def "JSON inspection accepts one real value without changing numbers order or duplicate members"() {
        given:
        byte[] bytes = '{"name":"語彙","amount":-0.000e+30,"name":null}'.getBytes(StandardCharsets.UTF_8)
        Path file = Files.write(directory.resolve('sample.json'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new JsonFileDetector(), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes() - bytes.length
            Files.readAllBytes(file) == bytes
        }
    }

    def "JSON parser preserves an underlying filesystem read failure"() {
        given:
        byte[] bytes = '[1,2]'.getBytes(StandardCharsets.UTF_8)
        Path file = Files.write(directory.resolve('sample.json'), bytes)
        def failure = new IOException('Sample file read failed')
        def channel = new PrefixThenFailureChannel(FileChannel.open(file, StandardOpenOption.READ), failure)
        def boundaryProvider = Stub(FileSystemProvider) {
            newFileChannel(_, _, _) >> channel
        }
        def boundaryFileSystem = Stub(FileSystem) {
            provider() >> boundaryProvider
        }
        Path boundaryPath = Stub(Path) {
            getFileSystem() >> boundaryFileSystem
        }
        def budget = new FileInspectionBudgetBuilder().build()
        FileInspectionResult result = null

        when:
        result = FileContentInspection.inspect(new JsonFileDetector(), boundaryPath, budget)

        then:
        IOException thrownFailure = thrown()
        verifyAll {
            thrownFailure.is(failure)
            result == null
            channel.prefixBytesRead == PrefixThenFailureChannel.PREFIX_LENGTH
            channel.failurePosition == PrefixThenFailureChannel.PREFIX_LENGTH
            channel.readsAfterFailure == 0
            !channel.isOpen()
            budget.remainingPhysicalBytes() == PASSES * bytes.length - PrefixThenFailureChannel.PREFIX_LENGTH
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes() - PrefixThenFailureChannel.PREFIX_LENGTH
            Files.readAllBytes(file) == bytes
        }

        cleanup:
        channel.close()
    }

    def "JSON inspection accepts exactly one scalar array or object value"() {
        given:
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8)
        Path file = Files.write(directory.resolve('sample.json'), bytes)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(bytes.length).build()

        when:
        def result = FileContentInspection.inspect(new JsonFileDetector(), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            budget.remainingExpandedBytes() == 0
            Files.readAllBytes(file) == bytes
        }

        where:
        json << ['null', 'true', '12e3000', '"語彙"', '[]', '{}', ' [1,null,{"a":false}] \r\n']
    }

    def "JSON inspection rejects empty whitespace multiple roots and malformed text"() {
        given:
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8)
        Path file = Files.write(directory.resolve('sample.json'), bytes)

        when:
        def result = FileContentInspection.inspect(new JsonFileDetector(), file, new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            Files.readAllBytes(file) == bytes
        }

        where:
        json << ['', ' \r\n\t', '{} []', '[1,]', '{"name":}', '"unfinished']
    }

    def "JSON inspection accepts UTF-8 with or without a BOM and refuses UTF-16 even with a BOM"() {
        given:
        Path file = Files.write(directory.resolve('sample.json'), bytes)

        when:
        def result = FileContentInspection.inspect(new JsonFileDetector(), file, new FileInspectionBudgetBuilder().build())

        then:
        verifyAll {
            result == expected
            Files.readAllBytes(file) == bytes
        }

        where:
        bytes                                                                                  || expected
        ([255, 254] + '{"name":"語彙"}'.getBytes(StandardCharsets.UTF_16LE).toList()) as byte[]           || FileInspectionResult.MISMATCH
        ([254, 255] + '["語"]'.getBytes(StandardCharsets.UTF_16BE).toList()) as byte[]                     || FileInspectionResult.MISMATCH
        '{"name":"語彙"}'.getBytes(StandardCharsets.UTF_8)                                                 || FileInspectionResult.MATCH
        ([239, 187, 191] + '{"name":"語彙"}'.getBytes(StandardCharsets.UTF_8).toList()) as byte[]          || FileInspectionResult.MATCH
        '{"a":1}'.getBytes(StandardCharsets.UTF_16LE)                                            || FileInspectionResult.MISMATCH
        ([239, 187, 191] + 'null'.bytes.toList()) as byte[]                                || FileInspectionResult.MATCH
        [34, 0, 34] as byte[]                                                                   || FileInspectionResult.MISMATCH
        [34, 195, 34] as byte[]                                                                 || FileInspectionResult.MISMATCH
    }

    def "JSON parser constraints classify depth number string and name limits as complexity"() {
        given:
        String json = switch (scenario) {
            case JsonConstraint.DEPTH -> '[[]]'
            case JsonConstraint.NUMBER -> '12345'
            case JsonConstraint.STRING -> '"' + ('a' * 20000) + '"'
            case JsonConstraint.NAME -> '{"' + ('a' * 20000) + '":0}'
        }
        byte[] bytes = json.bytes
        Path file = Files.write(directory.resolve('sample.json'), bytes)
        def budget = new FileInspectionBudgetBuilder()
                .jsonMaximumDepth(1).jsonMaximumNumberLength(3).jsonMaximumStringLength(8).jsonMaximumNameLength(8).build()
        def global = StreamReadConstraints.defaults()

        def logs = RefusalLog.capture()

        when:
        def result = FileContentInspection.inspect(new JsonFileDetector(), file, budget)

        then:
        verifyAll {
            logs.refusals() == ['FINE File inspection refused: rule=complexity stage=path']
            result == FileInspectionResult.TOO_COMPLEX
            StreamReadConstraints.defaults().is(global)
            Files.readAllBytes(file) == bytes
        }

        cleanup:
        logs?.close()

        where:
        scenario << JsonConstraint.values()
    }

    def "stream inspection accepts one JSON value from an unknown stream and charges its bytes once"() {
        given:
        byte[] bytes = '{"name":"abcd"}'.bytes
        def source = new ByteArrayInputStream(bytes)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(bytes.length).build()

        when:
        def result = new JsonFileDetector().inspect(source, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            budget.remainingExpandedBytes() == 0
            source.available() == 0
        }
    }

    def "stream inspection rejects content that is not exactly one JSON value"() {
        given:
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = new JsonFileDetector().inspect(new ByteArrayInputStream(content.bytes), budget)

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes() - content.bytes.length
        }

        where:
        content << ['', '{"a":1} 2', '{"a":']
    }

    def "stream inspection of a document one byte past its allowance is expanded size exhaustion without decoding the extra byte"() {
        given:
        byte[] bytes = 'null!'.bytes
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(4).build()

        when:
        def result = FileContentInspection.inspect(new JsonFileDetector(), new ByteArrayInputStream(bytes), budget)

        then:
        verifyAll {
            result == FileInspectionResult.EXPANDED_TOO_LARGE
            budget.remainingExpandedBytes() == 0
        }
    }

    def "JSON byte exhaustion during a token is expanded size exhaustion with bounded actual reads"() {
        given:
        byte[] bytes = ('"' + ('a' * 10000) + '"').bytes
        Path file = Files.write(directory.resolve('sample.json'), bytes)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(5000).build()

        when:
        def result = FileContentInspection.inspect(new JsonFileDetector(), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.EXPANDED_TOO_LARGE
            budget.remainingExpandedBytes() == 0
            budget.remainingPhysicalBytes() == PASSES * bytes.length - 5000
            Files.readAllBytes(file) == bytes
        }
    }

    private enum JsonConstraint { DEPTH, NUMBER, STRING, NAME }
}
