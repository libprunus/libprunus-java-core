package org.libprunus.file

import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import spock.lang.Specification

class FileInspectionBudgetSpec extends Specification {
    private static final int PASSES = FileInspectionBudget.MAXIMUM_READ_PASSES

    def "an overflowing physical traversal allowance is complexity before any byte consumption"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(1).build()

        when:
        budget.prepareFile(Long.MAX_VALUE)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            budget.remainingPhysicalBytes() == 0
            budget.remainingExpandedBytes() == 1
        }
    }

    def "a file size whose pass multiple fits but whose work total overflows is complexity and leaves no physical allowance"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(1).build()

        when:
        budget.prepareFile(Long.MAX_VALUE.intdiv(PASSES))

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            budget.remainingPhysicalBytes() == 0
            budget.remainingExpandedBytes() == 1
        }
    }

    def "a negative file size is refused and leaves the physical allowance unconfigured"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(8).build()

        when:
        budget.prepareFile(-1)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'A file size cannot be negative'
            budget.remainingPhysicalBytes() == 0
            budget.remainingExpandedBytes() == 8
        }
    }

    def "preparing the same file size again keeps the traversal allowance the first preparation set"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(8).build()
        budget.prepareFile(4)
        budget.consumePhysicalBytes(10)

        when:
        budget.prepareFile(4)

        then:
        budget.remainingPhysicalBytes() == 4L * PASSES - 10
    }

    def "a negative physical read count is refused without being charged"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(8).build()
        budget.prepareFile(4)

        when:
        budget.consumePhysicalBytes(-1)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'A physical read count cannot be negative'
            budget.remainingPhysicalBytes() == 4L * PASSES
            budget.remainingExpandedBytes() == 8
        }
    }

    def "a physical read count past the remaining traversal allowance is complexity and is not charged"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(8).build()
        budget.prepareFile(4)
        budget.consumePhysicalBytes(30)

        when:
        budget.consumePhysicalBytes(3)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            budget.remainingPhysicalBytes() == 2
            budget.remainingExpandedBytes() == 8
        }
    }

    def "a physical read count exactly at the remaining traversal allowance is accepted"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(8).build()
        budget.prepareFile(4)
        budget.consumePhysicalBytes(30)

        when:
        budget.consumePhysicalBytes(2)

        then:
        noExceptionThrown()
        verifyAll {
            budget.remainingPhysicalBytes() == 0
            budget.remainingExpandedBytes() == 8
        }
    }

    def "a negative expanded read count is refused without being charged"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(8).build()
        budget.prepareFile(4)

        when:
        budget.consumeExpandedBytes(-1)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'An expanded read count cannot be negative'
            budget.remainingExpandedBytes() == 8
            budget.remainingPhysicalBytes() == 4L * PASSES
        }
    }

    def "an expanded read count that would overflow the running total is expanded size exhaustion and is not charged"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(8).build()
        budget.prepareFile(4)
        budget.consumeExpandedBytes(1)

        when:
        budget.consumeExpandedBytes(Long.MAX_VALUE)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.EXPANDED_TOO_LARGE
            budget.remainingExpandedBytes() == 7
            budget.remainingPhysicalBytes() == 4L * PASSES
        }
    }

    def "an expanded read count past the expanded allowance is expanded size exhaustion"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(8).build()
        budget.prepareFile(4)
        budget.consumeExpandedBytes(5)

        when:
        budget.consumeExpandedBytes(4)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.EXPANDED_TOO_LARGE
            budget.remainingExpandedBytes() == 0
            budget.remainingPhysicalBytes() == 4L * PASSES
        }
    }

    def "an expanded read count exactly at the expanded allowance is accepted"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(8).build()
        budget.prepareFile(4)
        budget.consumeExpandedBytes(5)

        when:
        budget.consumeExpandedBytes(3)

        then:
        noExceptionThrown()
        verifyAll {
            budget.remainingExpandedBytes() == 0
            budget.remainingPhysicalBytes() == 4L * PASSES
        }
    }

    def "zero byte physical and expanded read counts are accepted and charge nothing"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(8).build()
        budget.prepareFile(4)

        when:
        budget.consumePhysicalBytes(0)
        budget.consumeExpandedBytes(0)

        then:
        noExceptionThrown()
        verifyAll {
            budget.remainingPhysicalBytes() == 4L * PASSES
            budget.remainingExpandedBytes() == 8
        }
    }

    def "expanded streams accept EOF exactly at their byte allowance"() {
        given:
        byte[] bytes = 'abcd'.bytes
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(bytes.length).build()
        budget.prepareFile(1)
        def source = new ByteArrayInputStream(bytes)
        def expanded = budget.expandedStream(source)

        when:
        byte[] read = expanded.readAllBytes()
        int ending = expanded.read()

        then:
        verifyAll {
            read == bytes
            ending == -1
            source.available() == 0
            budget.remainingExpandedBytes() == 0
            budget.remainingPhysicalBytes() == PASSES
        }
    }

    def "expanded exhaustion reads one overflow byte and stops before consuming the remaining source"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(4).build()
        budget.prepareFile(1)
        def source = new ByteArrayInputStream('abcd efghijk'.bytes)
        def expanded = budget.expandedStream(source)
        byte[] accepted = expanded.readNBytes(4)

        when:
        expanded.read()

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.EXPANDED_TOO_LARGE
            accepted == 'abcd'.bytes
            source.available() == 7
            budget.remainingExpandedBytes() == 0
            budget.remainingPhysicalBytes() == PASSES
        }
    }

    def "the overflow byte read from an exhausted expanded stream is charged to the budget"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(4).build()
        def expanded = budget.expandedStream(new ByteArrayInputStream('abcd efghijk'.bytes))
        expanded.readNBytes(4)
        try {
            expanded.read()
            assert false
        } catch (FileInspectionBudget.Exceeded ignored) {
        }

        when:
        budget.consumeExpandedBytes(0)

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.EXPANDED_TOO_LARGE
            budget.expandedBytesRead == 5
        }
    }

    def "expanded skips count output bytes without charging physical file reads"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(4).build()
        budget.prepareFile(1)
        def expanded = budget.expandedStream(new ByteArrayInputStream('abcd'.bytes))

        when:
        long skipped = expanded.skip(4)
        int ending = expanded.read()

        then:
        verifyAll {
            skipped == 4
            ending == -1
            budget.remainingExpandedBytes() == 0
            budget.remainingPhysicalBytes() == PASSES
        }
    }

    def "a read after expanded exhaustion is refused again without touching the source"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(4).build()
        def source = new ByteArrayInputStream('abcd efghijk'.bytes)
        def expanded = budget.expandedStream(source)
        expanded.readNBytes(4)
        try {
            expanded.read()
            assert false
        } catch (FileInspectionBudget.Exceeded ignored) {
        }
        int availableBefore = source.available()

        when:
        expanded.read()

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.EXPANDED_TOO_LARGE
            source.available() == availableBefore
            budget.remainingExpandedBytes() == 0
        }
    }

    def "expanded skips of a non-positive count return zero without reading the source or charging the budget"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(4).build()
        def source = new ByteArrayInputStream('abcd'.bytes)
        def expanded = budget.expandedStream(source)

        when:
        long skipped = expanded.skip(count)

        then:
        verifyAll {
            skipped == 0
            source.available() == 4
            budget.remainingExpandedBytes() == 4
        }

        where:
        count << [0, -1]
    }

    def "expanded skips stop at the end of the source and charge only the bytes actually skipped"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(8).build()
        def source = new ByteArrayInputStream('pe'.bytes)
        def expanded = budget.expandedStream(source)

        when:
        long skipped = expanded.skip(4)

        then:
        verifyAll {
            skipped == 2
            source.available() == 0
            budget.remainingExpandedBytes() == 6
        }
    }

    def "expanded single byte reads return each byte in turn and then the end marker"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(2).build()
        def expanded = budget.expandedStream(new ByteArrayInputStream('ab'.bytes))

        when:
        int first = expanded.read()
        int second = expanded.read()
        int ending = expanded.read()

        then:
        verifyAll {
            first == 97
            second == 98
            ending == -1
            budget.remainingExpandedBytes() == 0
        }
    }

    def "expansion preserves the original IO failure without inventing output"() {
        given:
        IOException failure = new IOException('Expansion input is unreadable')
        InputStream source = new InputStream() {
            @Override int read() throws IOException { throw failure }
        }
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(4).build()
        budget.prepareFile(1)
        def expanded = budget.expandedStream(source)

        when:
        expanded.read()

        then:
        def actual = thrown(IOException)
        verifyAll {
            actual.is(failure)
            budget.remainingExpandedBytes() == 4
            budget.remainingPhysicalBytes() == PASSES
        }
    }

    def "a member past the member limit is member exhaustion and is not counted"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumMembers(limit).build()
        limit.times { budget.consumeMember() }

        when:
        budget.consumeMember()

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_MANY_MEMBERS
            budget.membersVisited == limit
        }

        where:
        limit << [1, 3]
    }

    def "members up to the member limit are all accepted"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumMembers(limit).build()

        when:
        limit.times { budget.consumeMember() }

        then:
        noExceptionThrown()
        budget.membersVisited == limit

        where:
        limit << [1, 3]
    }

    def "cached work is bounded by real file size independently of expansion allowance"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(expandedBytes).maximumMembers(1).build()
        budget.prepareFile(1)
        (PASSES + 1).times { budget.consumeWork() }

        when:
        budget.consumeWork()

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            budget.remainingExpandedBytes() == expandedBytes
            budget.remainingPhysicalBytes() == PASSES
        }

        where:
        expandedBytes << [1, 100000]
    }

    def "container depth permits siblings after leaving the current container"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumDepth(1).build()
        budget.enterContainer()
        budget.leaveContainer()
        budget.enterContainer()

        when:
        budget.enterContainer()

        then:
        def exhausted = thrown(FileInspectionBudget.Exceeded)
        verifyAll {
            exhausted.result() == FileInspectionResult.TOO_COMPLEX
            budget.depth == 1
        }
    }

    def "leaving a container that was never entered is refused and keeps the depth at zero"() {
        given:
        def budget = new FileInspectionBudgetBuilder().maximumDepth(1).build()

        when:
        budget.leaveContainer()

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'No inspected container is open'
            budget.depth == 0
        }
    }
}
