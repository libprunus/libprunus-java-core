package org.libprunus.document.markdown.fixture

import static org.libprunus.document.markdown.MarkdownSource.SectionBound.*
import static org.libprunus.document.markdown.MarkdownSource.SectionCounter.*

import org.libprunus.document.markdown.MarkdownSource.SectionAllowance
import org.libprunus.document.markdown.MarkdownSource.SectionCost
import org.libprunus.document.markdown.MarkdownSource.SectionCounter
import org.libprunus.document.markdown.MarkdownSource.SectionLimit

final class SectionLedger implements SectionAllowance {
    enum Remaining {
        INDIVIDUAL_SMALLER,
        BATCH_SMALLER,
        TIED
    }

    long individualUnits = Long.MAX_VALUE
    long batchUnits = Long.MAX_VALUE
    long individualCharacters = Long.MAX_VALUE
    long batchCharacters = Long.MAX_VALUE
    int cancelAfter = Integer.MAX_VALUE
    final List<List<Long>> requested = []
    final List<List<Long>> admitted = []

    @Override
    Optional<SectionLimit> reserve(SectionCost next) {
        long units = next.planUnits()
        long characters = next.markdownSourceCharacters()
        List<Long> cost = [units, characters]
        requested.add(cost)
        if (units > Math.min(individualUnits, batchUnits)) {
            return Optional.of(new SectionLimit(PLAN_UNITS, individualUnits < batchUnits ? INDIVIDUAL : BATCH))
        }
        if (characters > Math.min(individualCharacters, batchCharacters)) {
            return Optional.of(new SectionLimit(MARKDOWN_SOURCE_CHARACTERS,
                    individualCharacters < batchCharacters ? INDIVIDUAL : BATCH))
        }
        individualUnits -= units
        batchUnits -= units
        individualCharacters -= characters
        batchCharacters -= characters
        admitted.add(cost)
        Optional.empty()
    }

    @Override
    boolean cancelled() {
        admitted.size() >= cancelAfter
    }

    void setRemaining(SectionCounter counter, long amount, Remaining remaining) {
        long individual = remaining == Remaining.BATCH_SMALLER ? amount + 1 : amount
        long batch = remaining == Remaining.INDIVIDUAL_SMALLER ? amount + 1 : amount
        switch (counter) {
            case PLAN_UNITS:
                individualUnits = individual
                batchUnits = batch
                break
            case MARKDOWN_SOURCE_CHARACTERS:
                individualCharacters = individual
                batchCharacters = batch
                break
        }
    }
}
