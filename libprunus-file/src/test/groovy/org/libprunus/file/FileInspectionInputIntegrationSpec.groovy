package org.libprunus.file

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import spock.lang.Specification
import spock.lang.TempDir

class FileInspectionInputIntegrationSpec extends Specification {
    private static final int PASSES = FileInspectionBudget.MAXIMUM_READ_PASSES

    @TempDir Path directory

    def "random reads repeated reads and streamed skips all count actual bytes"() {
        given:
        byte[] bytes = 'abcdefghij'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()
        def input = new FileInspectionInput(file, budget)
        byte[] buffer = new byte[4]

        when:
        input.readFully(0, buffer, 0, 4)
        input.readFully(0, buffer, 0, 4)
        long skipped = input.stream(4, 6).skip(6)

        then:
        verifyAll {
            buffer == 'abcd'.bytes
            skipped == 6
            budget.remainingPhysicalBytes() == PASSES * bytes.length - 14
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(file) == bytes
        }

        cleanup:
        input.close()
    }

    def "a positional read outside the file is refused before any read or destination mutation"() {
        given:
        byte[] bytes = 'abcdefghij'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()
        def input = new FileInspectionInput(file, budget)
        byte[] destination = [65, 65, 65, 65] as byte[]

        when:
        input.read(offset, destination, 0, 4)

        then:
        thrown(EOFException)
        verifyAll {
            destination == ([65, 65, 65, 65] as byte[])
            budget.remainingPhysicalBytes() == PASSES * bytes.length
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
        }

        cleanup:
        input.close()

        where:
        offset << [-1L, 11L, Long.MAX_VALUE]
    }

    def "a zero length positional read returns zero without reading or charging the budget"() {
        given:
        byte[] bytes = 'abcdefghij'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()
        def input = new FileInspectionInput(file, budget)
        byte[] destination = [65, 65, 65, 65] as byte[]

        when:
        int count = input.read(2, destination, 0, 0)

        then:
        verifyAll {
            count == 0
            destination == ([65, 65, 65, 65] as byte[])
            budget.remainingPhysicalBytes() == PASSES * bytes.length
        }

        cleanup:
        input.close()
    }

    def "a positional read exactly at the end of the file returns the end marker without charging the budget"() {
        given:
        byte[] bytes = 'abcdefghij'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()
        def input = new FileInspectionInput(file, budget)
        byte[] destination = [65] as byte[]

        when:
        int count = input.read(10, destination, 0, 1)

        then:
        verifyAll {
            count == -1
            destination == ([65] as byte[])
            budget.remainingPhysicalBytes() == PASSES * bytes.length
        }

        cleanup:
        input.close()
    }

    def "physical rereads stop at the traversal limit without spending expansion allowance"() {
        given:
        byte[] bytes = 'abcdefghij'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(1).build()
        def input = new FileInspectionInput(file, budget)
        byte[] buffer = new byte[bytes.length]
        PASSES.times { input.readFully(0, buffer, 0, buffer.length) }
        byte[] blocked = [65] as byte[]

        when:
        input.read(0, blocked, 0, 1)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            buffer == bytes
            blocked == ([65] as byte[])
            budget.remainingPhysicalBytes() == 0
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(file) == bytes
        }

        cleanup:
        input.close()
    }

    def "partial physical reads stop at the remaining traversal allowance"() {
        given:
        byte[] bytes = 'abcdefghij'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(1).build()
        def input = new FileInspectionInput(file, budget)
        7.times { input.readFully(0, new byte[10], 0, 10) }
        input.readFully(0, new byte[9], 0, 9)
        byte[] destination = [65, 65, 65, 65] as byte[]

        when:
        int count = input.read(0, destination, 0, destination.length)

        then:
        verifyAll {
            count == 1
            destination == ([97, 65, 65, 65] as byte[])
            budget.remainingPhysicalBytes() == 0
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(file) == bytes
        }

        cleanup:
        input.close()
    }

    def "a truncated file is a genuine IO failure rather than a malformed range"() {
        given:
        byte[] bytes = 'abcd'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()
        def input = new FileInspectionInput(file, budget)
        FileChannel.open(file, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).close()
        byte[] destination = [65] as byte[]

        when:
        input.read(0, destination, 0, destination.length)

        then:
        def failure = thrown(IOException)
        verifyAll {
            !(failure instanceof EOFException)
            failure.message == 'Inspected file was truncated'
            input.size() == bytes.length
            Files.size(file) == 0
            destination == ([65] as byte[])
            budget.remainingPhysicalBytes() == PASSES * bytes.length
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
        }

        cleanup:
        input.close()
    }

    def "invalid positional ranges are refused before any read or destination mutation"() {
        given:
        byte[] bytes = 'abcdefghij'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()
        def input = new FileInspectionInput(file, budget)
        byte[] destination = [65, 65, 65, 65] as byte[]

        when:
        input.readFully(offset, destination, 0, length)

        then:
        thrown(EOFException)
        verifyAll {
            budget.remainingPhysicalBytes() == PASSES * bytes.length
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            destination == ([65, 65, 65, 65] as byte[])
            Files.readAllBytes(file) == bytes
        }

        cleanup:
        input.close()

        where:
        offset         | length
        -1             | 1
        9              | 2
        Long.MAX_VALUE | 1
    }

    def "bounded physical streams enforce their own extent without spending expansion allowance"() {
        given:
        byte[] bytes = 'abcdefghij'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(4).build()
        def input = new FileInspectionInput(file, budget)
        def stream = input.stream(3, 4)

        when:
        byte[] read = stream.readAllBytes()
        int ending = stream.read()

        then:
        verifyAll {
            read == 'defg'.bytes
            ending == -1
            budget.remainingPhysicalBytes() == PASSES * bytes.length - 4
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(file) == bytes
        }

        cleanup:
        input.close()
    }

    def "invalid stream ranges are refused before any read"() {
        given:
        byte[] bytes = 'abcdefghij'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()
        def input = new FileInspectionInput(file, budget)

        when:
        input.stream(offset, length)

        then:
        thrown(EOFException)
        verifyAll {
            budget.remainingPhysicalBytes() == PASSES * bytes.length
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
        }

        cleanup:
        input.close()

        where:
        offset | length
        -1     | 1
        0      | -1
        11     | 0
        5      | 6
    }

    def "single byte reads of a bounded physical stream return each byte in turn and then the end marker"() {
        given:
        byte[] bytes = 'abcdefghij'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()
        def input = new FileInspectionInput(file, budget)
        def stream = input.stream(3, 2)

        when:
        int first = stream.read()
        int second = stream.read()
        int ending = stream.read()

        then:
        verifyAll {
            first == 100
            second == 101
            ending == -1
            budget.remainingPhysicalBytes() == PASSES * bytes.length - 2
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
        }

        cleanup:
        input.close()
    }

    def "skips of a non-positive count on a bounded physical stream move nothing and charge nothing"() {
        given:
        byte[] bytes = 'abcdefghij'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()
        def input = new FileInspectionInput(file, budget)
        def stream = input.stream(3, 4)

        when:
        long skipped = stream.skip(count)
        int next = stream.read()

        then:
        verifyAll {
            skipped == 0
            next == 100
            budget.remainingPhysicalBytes() == PASSES * bytes.length - 1
        }

        cleanup:
        input.close()

        where:
        count << [0L, -3L]
    }

    def "physical streams over the tail of the file and over an empty range at the end are accepted"() {
        given:
        byte[] bytes = 'abcdefghij'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()
        def input = new FileInspectionInput(file, budget)

        when:
        byte[] tail = input.stream(5, 5).readAllBytes()
        byte[] empty = input.stream(10, 0).readAllBytes()

        then:
        verifyAll {
            tail == 'fghij'.bytes
            empty.length == 0
            budget.remainingPhysicalBytes() == PASSES * bytes.length - 5
        }

        cleanup:
        input.close()
    }

    def "JSON document streams count raw document bytes once and allow exact size EOF"() {
        given:
        byte[] bytes = 'null'.bytes
        Path file = Files.write(directory.resolve('sample.json'), bytes)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(bytes.length).build()
        def input = new FileInspectionInput(file, budget)
        def stream = input.documentStream()

        when:
        byte[] read = stream.readAllBytes()
        int ending = stream.read()

        then:
        verifyAll {
            read == bytes
            ending == -1
            budget.remainingExpandedBytes() == 0
            budget.remainingPhysicalBytes() == PASSES * bytes.length - bytes.length
            Files.readAllBytes(file) == bytes
        }

        cleanup:
        input.close()
    }

    def "document reads stop before physical IO beyond their expansion allowance"() {
        given:
        byte[] bytes = 'null'.bytes
        Path file = Files.write(directory.resolve('sample.json'), bytes)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(3).build()
        def input = new FileInspectionInput(file, budget)
        def stream = input.documentStream()
        byte[] accepted = stream.readNBytes(3)

        when:
        stream.read()

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.EXPANDED_TOO_LARGE
            accepted == 'nul'.bytes
            budget.remainingExpandedBytes() == 0
            budget.remainingPhysicalBytes() == PASSES * bytes.length - 3
            Files.readAllBytes(file) == bytes
        }

        cleanup:
        input.close()
    }

    def "reopening the same file retains its physical read bound"() {
        given:
        byte[] bytes = 'abcd'.bytes
        Path file = Files.write(directory.resolve('sample.txt'), bytes)
        def budget = new FileInspectionBudgetBuilder().build()
        PASSES.times {
            new FileInspectionInput(file, budget).withCloseable { input -> input.readFully(0, new byte[bytes.length], 0, bytes.length) }
        }
        def reopened = new FileInspectionInput(file, budget)
        byte[] destination = [65] as byte[]

        when:
        reopened.read(0, destination, 0, 1)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            destination == ([65] as byte[])
            budget.remainingPhysicalBytes() == 0
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(file) == bytes
        }

        cleanup:
        reopened.close()
    }

    def "a budget cannot reset its traversal bound by opening a different sized file"() {
        given:
        byte[] firstBytes = 'abcd'.bytes
        byte[] secondBytes = 'efghi'.bytes
        Path first = Files.write(directory.resolve('first.txt'), firstBytes)
        Path second = Files.write(directory.resolve('second.txt'), secondBytes)
        def budget = new FileInspectionBudgetBuilder().build()
        new FileInspectionInput(first, budget).withCloseable { input ->
            input.readFully(0, new byte[firstBytes.length], 0, firstBytes.length)
        }

        when:
        new FileInspectionInput(second, budget)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message.contains('one file')
            budget.remainingPhysicalBytes() == (PASSES - 1L) * firstBytes.length
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(first) == firstBytes
            Files.readAllBytes(second) == secondBytes
        }
    }
}
