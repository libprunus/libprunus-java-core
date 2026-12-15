package org.libprunus.document.markdown

import static org.libprunus.document.markdown.fixture.MarkdownSourceFixtures.*

import ch.qos.logback.classic.Level
import org.libprunus.document.DocumentRefusal
import org.libprunus.document.markdown.MarkdownSource.BlockInput
import org.libprunus.document.markdown.MarkdownSource.Insertion
import org.libprunus.document.markdown.fixture.RefusalLog
import org.libprunus.document.markdown.fixture.SectionLedger
import org.libprunus.document.rendering.MarkdownRefusal
import spock.lang.ResourceLock
import spock.lang.Specification

@ResourceLock('org.libprunus.document')
class MarkdownSourceRefusalLogIntegrationSpec extends Specification {
    private static final String INSERTED_AUTOLINK_TEXT = 'www.example.invalid'

    private enum Refusal {
        LOCATION,
        INSERTION,
        BLOCK,
        PARSED_BLOCK,
        PLAN_UNITS,
        SOURCE_CHARACTERS,
        CANCELLED

        Object attempt(MarkdownTree tree, SectionLedger ledger) {
            switch (this) {
                case LOCATION -> MarkdownInsertions.locate(tree, [slot(0, 0, Integer.MAX_VALUE)])
                case INSERTION -> {
                    def at = locations(tree, [slot(0, 0, 4)]).getFirst()
                    MarkdownSource.plan(tree, [new Insertion.Text(at, INSERTED_AUTOLINK_TEXT)], ledger)
                }
                case BLOCK -> MarkdownSource.planBlocks([new BlockInput.Literal('www.example.invalid')], ledger)
                case PARSED_BLOCK -> MarkdownSource.planBlocks([new BlockInput.Parsed(tree)], ledger)
                case PLAN_UNITS, SOURCE_CHARACTERS, CANCELLED -> MarkdownSource.plan(tree, [], ledger)
            }
        }
    }

    def 'logs a redacted refusal once and publishes no locations or plan'() {
        given:
        MarkdownTree tree = parse(source)
        def ledger = new SectionLedger(individualUnits: units, individualCharacters: characters, cancelAfter: stop)
        def capture = new RefusalLog(MarkdownSource.packageName)

        when:
        def result = refusal.attempt(tree, ledger)

        then:
        verifyAll {
            result == expected
            ledger.admitted.size() == admitted
            capture.events() == [[logger.name, Level.DEBUG, message, null]]
        }

        cleanup:
        capture?.close()

        where:
        refusal                  | source                              | units | characters | stop              || expected                                                                     | admitted | logger | message
        Refusal.LOCATION         | 'slot'                              | 10    | 10         | Integer.MAX_VALUE || new MarkdownInsertions.Result.Misplaced(0)                                    | 0        | DocumentRefusal | 'Document refused: rule=POSITION stage=LOCATE'
        Refusal.INSERTION        | 'slot'                              | 10    | INSERTED_AUTOLINK_TEXT.length() | Integer.MAX_VALUE || new MarkdownSource.Result.Misplaced(0, 0)                                        | 2        | DocumentRefusal | 'Document refused: rule=POSITION stage=PLAN'
        Refusal.INSERTION        | 'slot'                              | 10    | INSERTED_AUTOLINK_TEXT.length() - 1 | Integer.MAX_VALUE || new MarkdownSource.Result.Limited(MarkdownSource.SectionCounter.MARKDOWN_SOURCE_CHARACTERS, MarkdownSource.SectionBound.INDIVIDUAL) | 0 | DocumentRefusal | 'Document refused: rule=MARKDOWN_SOURCE_CHARACTERS stage=PLAN'
        Refusal.BLOCK            | 'slot'                              | 10    | 10         | Integer.MAX_VALUE || new MarkdownSource.Result.Misplaced(0, 0)                                        | 0        | DocumentRefusal | 'Document refused: rule=POSITION stage=PLAN_BLOCKS'
        Refusal.PARSED_BLOCK     | '[https://example.invalid](javascript:blocked)' | 10 | 10 | Integer.MAX_VALUE || new MarkdownSource.Result.Misplaced(0, 1) | 1 | DocumentRefusal | 'Document refused: rule=POSITION stage=PLAN_BLOCKS'
        Refusal.PLAN_UNITS       | 'slot'                              | 0     | 10         | Integer.MAX_VALUE || new MarkdownSource.Result.Limited(MarkdownSource.SectionCounter.PLAN_UNITS, MarkdownSource.SectionBound.INDIVIDUAL) | 0 | DocumentRefusal | 'Document refused: rule=PLAN_UNITS stage=PLAN'
        Refusal.SOURCE_CHARACTERS| 'note[^one]\n\n[^one]: Detail.'  | 10    | 0          | Integer.MAX_VALUE || new MarkdownSource.Result.Limited(MarkdownSource.SectionCounter.MARKDOWN_SOURCE_CHARACTERS, MarkdownSource.SectionBound.INDIVIDUAL) | 1 | DocumentRefusal | 'Document refused: rule=MARKDOWN_SOURCE_CHARACTERS stage=PLAN'
        Refusal.CANCELLED        | 'slot'                              | 10    | 10         | 0                 || new MarkdownSource.Result.Cancelled()                                         | 0        | MarkdownRefusal | 'Markdown refused: rule=CANCELLED stage=PLAN'
    }
}
