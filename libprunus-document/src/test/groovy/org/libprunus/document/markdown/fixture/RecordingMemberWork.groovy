package org.libprunus.document.markdown.fixture

import org.libprunus.document.markdown.MarkdownBudget

final class RecordingMemberWork implements MarkdownBudget.MemberWork {
    private final Map<MarkdownBudget.Work, Long> totals = [:]

    private final MarkdownBudget.Work constrainedCounter
    private final long allowance

    RecordingMemberWork() {
        this(null, Long.MAX_VALUE)
    }

    RecordingMemberWork(MarkdownBudget.Work constrainedCounter, long allowance) {
        this.constrainedCounter = constrainedCounter
        this.allowance = allowance
    }

    @Override
    long remaining(MarkdownBudget.Work counter) {
        counter == constrainedCounter ? allowance - total(counter) : Long.MAX_VALUE
    }

    @Override
    void charge(MarkdownBudget.Work counter, long units) {
        totals[counter] = total(counter) + units
    }

    long total(MarkdownBudget.Work counter) {
        totals.getOrDefault(counter, 0L)
    }
}
