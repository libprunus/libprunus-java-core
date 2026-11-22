package org.libprunus.file

import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import spock.lang.Specification

class JsonFileDetectorSpec extends Specification {
    def "a single byte read returns each document byte in turn and then the end marker"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(2).build()
        def stream = JsonFileDetector.documentStream(new ByteArrayInputStream('ab'.bytes), budget)

        when:
        int first = stream.read()
        int second = stream.read()
        int ending = stream.read()

        then:
        verifyAll {
            first == 97
            second == 98
            ending == -1
            budget.remainingExpandedBytes() == 0
        }
    }

    def "a zero length read returns zero without reading the source or charging the budget"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(2).build()
        def source = new ByteArrayInputStream('ab'.bytes)
        def stream = JsonFileDetector.documentStream(source, budget)

        when:
        int count = stream.read(new byte[2], 0, 0)

        then:
        verifyAll {
            count == 0
            source.available() == 2
            budget.remainingExpandedBytes() == 2
        }
    }

    def "a read bounded by the remaining allowance returns only the allowed bytes and charges them"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(3).build()
        def source = new ByteArrayInputStream('abcdef'.bytes)
        def stream = JsonFileDetector.documentStream(source, budget)
        byte[] buffer = new byte[10]

        when:
        int count = stream.read(buffer, 0, buffer.length)

        then:
        verifyAll {
            count == 3
            Arrays.copyOf(buffer, 3) == 'abc'.bytes
            source.available() == 3
            budget.remainingExpandedBytes() == 0
        }
    }

    def "an exhausted allowance with a source that has one more byte is expanded size exhaustion and the probed byte is not charged"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(1).build()
        def source = new ByteArrayInputStream('ab'.bytes)
        def stream = JsonFileDetector.documentStream(source, budget)
        stream.read()

        when:
        stream.read(new byte[1], 0, 1)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.EXPANDED_TOO_LARGE
            source.available() == 0
            budget.remainingExpandedBytes() == 0
        }
    }

    def "the probed byte past an exhausted allowance is not charged to the budget"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(1).build()
        def stream = JsonFileDetector.documentStream(new ByteArrayInputStream('ab'.bytes), budget)
        stream.read()
        try {
            stream.read(new byte[1], 0, 1)
            assert false
        } catch (FileInspectionBudget.Exceeded ignored) {
        }

        when:
        budget.consumeExpandedBytes(0)

        then:
        noExceptionThrown()
        budget.expandedBytesRead == 1
    }

    def "a source that ends before the allowance is exhausted reports the end without charging anything"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(4).build()
        def stream = JsonFileDetector.documentStream(new ByteArrayInputStream(new byte[0]), budget)

        when:
        int count = stream.read(new byte[2], 0, 2)

        then:
        verifyAll {
            count == -1
            budget.remainingExpandedBytes() == 4
        }
    }
}
