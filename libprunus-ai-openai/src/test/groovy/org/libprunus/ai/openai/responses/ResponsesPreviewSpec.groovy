package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.json
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.outputText

import org.libprunus.json.JsonObject
import spock.lang.Specification

class ResponsesPreviewSpec extends Specification {
    private static final Map POSITION = [item_id: 'entry', output_index: 0, content_index: 0]
    private static final String FIRST = 'First visible fragment'
    private static final String SECOND = 'Second visible fragment'

    def 'preview publishes only the exact contiguous assistant text before a framing defect'() {
        given:
        def preview = new ResponsesPreview()
        List<String> seen = []
        def events = [
            ['response.created', [:]],
            ['response.in_progress', [:]],
            ['response.output_item.added', [output_index: 0, item: [id: 'entry', role: 'assistant', type: 'message']]],
            ['response.content_part.added', POSITION + [part: outputText('')]],
            ['response.output_text.delta', POSITION + [delta: FIRST]],
            ['response.output_text.done', POSITION],
            ['response.content_part.done', POSITION],
            ['response.content_part.added', POSITION + [content_index: 1, part: outputText('')]],
            ['response.output_text.delta', POSITION + [content_index: 1, delta: SECOND]]
        ]
        if (replaceAt >= 0) events.set(replaceAt, replacement)

        when:
        events.eachWithIndex { event, sequence ->
            preview.accept(json(event[1]) as JsonObject, sequence, ResponsesEventType.of(event[0] as String), seen::add)
        }

        then:
        seen == expected

        where:
        replaceAt | replacement                                                                                          || expected
        -1        | []                                                                                                   || [FIRST, SECOND]
        1         | ['response.created', [:]]                                                                            || []
        2         | ['response.output_item.added', [output_index: 0, item: [id: 'entry', role: 'user', type: 'message']]] || []
        2         | ['response.output_item.added', [output_index: 0, item: [id: 'entry', role: 'assistant', type: 'reasoning']]] || []
        2         | ['response.output_item.added', [output_index: 0, item: [id: '', role: 'assistant', type: 'message']]] || []
        3         | ['response.content_part.added', POSITION + [part: outputText('Preloaded')]]          || []
        4         | ['response.in_progress', [:]]                                                                        || []
        4         | ['response.output_text.delta', POSITION + [delta: null]]                                             || []
        4         | ['response.output_text.delta', POSITION + [output_index: 1, delta: FIRST]]                            || []
        4         | ['response.output_text.delta', POSITION + [output_index: 9223372036854775808G, delta: FIRST]]         || []
        5         | ['response.output_text.done', POSITION + [output_index: 1]]                                            || [FIRST]
        6         | ['response.content_part.done', POSITION + [content_index: 1]]                                         || [FIRST]
    }
}
