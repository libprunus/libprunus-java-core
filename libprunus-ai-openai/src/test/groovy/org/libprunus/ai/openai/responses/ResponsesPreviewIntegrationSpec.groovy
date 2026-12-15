package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.ExecutedAnswer
import spock.lang.Specification

class ResponsesPreviewIntegrationSpec extends Specification {
    private static final ReceptionLimits RECEPTION = ReceptionLimits.builder().recordBytes(BUDGET).records(24).build()

    private enum PreviewChange {
        NONE,
        SECOND_CONTENT_INDEX,
        SECOND_CONTENT_ITEM,
        SECOND_CONTENT_KIND,
        SECOND_CONTENT_ALREADY_POPULATED,
        FIRST_TEXT_DONE_INDEX,
        FIRST_CONTENT_DONE_INDEX,
        FIRST_ITEM_DONE_ID,
        SECOND_ITEM_INDEX,
        SECOND_ITEM_ROLE,
        SECOND_DELTA_NOT_TEXT,
        SECOND_DELTA_BEFORE_OPEN,
        INTERRUPTED
    }

    def 'the preview stages only contiguous text belonging to the currently open item and content'() {
        given:
        def prepared = prepare(delivery: Delivery.STREAM, reception: RECEPTION)
        def staged = []

        when:
        def completion = replay(prepared, stream(change), [scan: { fragment -> staged.add(fragment) }])

        then:
        verifyAll {
            staged == expected
            completion instanceof CallOutcome.Answered
            completion.answer() == new ExecutedAnswer.Candidate(new Answer.Text('North kite available'))
        }

        where:
        change                                       || expected
        PreviewChange.NONE                           || ['North ', 'kite', ' available']
        PreviewChange.SECOND_CONTENT_INDEX           || ['North ']
        PreviewChange.SECOND_CONTENT_ITEM            || ['North ']
        PreviewChange.SECOND_CONTENT_KIND            || ['North ']
        PreviewChange.SECOND_CONTENT_ALREADY_POPULATED || ['North ']
        PreviewChange.FIRST_TEXT_DONE_INDEX          || ['North ']
        PreviewChange.FIRST_CONTENT_DONE_INDEX       || ['North ']
        PreviewChange.FIRST_ITEM_DONE_ID             || ['North ', 'kite']
        PreviewChange.SECOND_ITEM_INDEX              || ['North ', 'kite']
        PreviewChange.SECOND_ITEM_ROLE               || ['North ', 'kite']
        PreviewChange.SECOND_DELTA_NOT_TEXT          || ['North ']
        PreviewChange.SECOND_DELTA_BEFORE_OPEN       || ['North ']
        PreviewChange.INTERRUPTED                    || ['North ']
    }

    private static String stream(PreviewChange change) {
        def first = [output_index: 0, item_id: 'first', content_index: 0]
        def second = first + [content_index: 1]
        def next = [output_index: 1, item_id: 'next', content_index: 0]
        def opening = outputText('')
        def firstItem = [id: 'first', type: 'message', role: 'assistant']
        def nextItem = [id: 'next', type: 'message', role: 'assistant']
        def rows = [
            ['response.created', [response: envelope(status: 'in_progress', output: [])]],
            ['response.in_progress', [response: envelope(status: 'in_progress', output: [])]],
            ['response.output_item.added', [output_index: 0, item: firstItem]],
            ['response.content_part.added', first + [part: opening]],
            ['response.output_text.delta', first + [delta: 'North ']],
            ['response.output_text.done', first],
            ['response.content_part.done', first + [part: outputText('North ')]],
            ['response.content_part.added', second + [part: opening]],
            ['response.output_text.delta', second + [delta: 'kite']],
            ['response.output_text.done', second],
            ['response.content_part.done', second + [part: outputText('kite')]],
            ['response.output_item.done', [output_index: 0, item: firstItem + [status: 'completed']]],
            ['response.output_item.added', [output_index: 1, item: nextItem]],
            ['response.content_part.added', next + [part: opening]],
            ['response.output_text.delta', next + [delta: ' available']],
            ['response.completed', [response: envelope(output: [message('North kite available')])]]
        ]
        switch (change) {
            case PreviewChange.NONE -> { }
            case PreviewChange.SECOND_CONTENT_INDEX -> rows[7][1] = rows[7][1] + [content_index: 0]
            case PreviewChange.SECOND_CONTENT_ITEM -> rows[7][1] = rows[7][1] + [item_id: 'neighbor']
            case PreviewChange.SECOND_CONTENT_KIND -> rows[7][1] = rows[7][1] + [part: [type: 'refusal', text: '']]
            case PreviewChange.SECOND_CONTENT_ALREADY_POPULATED -> rows[7][1] = rows[7][1] + [part: outputText('unverified')]
            case PreviewChange.FIRST_TEXT_DONE_INDEX -> rows[5][1] = first + [output_index: 1]
            case PreviewChange.FIRST_CONTENT_DONE_INDEX -> rows[6][1] = rows[6][1] + [content_index: 1]
            case PreviewChange.FIRST_ITEM_DONE_ID -> rows[11][1] = rows[11][1] + [item: [id: 'neighbor', type: 'message', status: 'completed']]
            case PreviewChange.SECOND_ITEM_INDEX -> rows[12][1] = rows[12][1] + [output_index: 0]
            case PreviewChange.SECOND_ITEM_ROLE -> rows[12][1] = rows[12][1] + [item: nextItem + [role: 'user']]
            case PreviewChange.SECOND_DELTA_NOT_TEXT -> rows[8][1] = second + [delta: 2]
            case PreviewChange.SECOND_DELTA_BEFORE_OPEN -> Collections.swap(rows, 7, 8)
            case PreviewChange.INTERRUPTED -> rows.add(5, ['response.unrecognized', [:]])
        }
        rows.withIndex().collect { row, index -> event(index, row[0], row[1]) }.join()
    }
}
