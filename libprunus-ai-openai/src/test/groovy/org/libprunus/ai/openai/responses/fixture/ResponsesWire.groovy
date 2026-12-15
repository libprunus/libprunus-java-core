package org.libprunus.ai.openai.responses.fixture

import static java.nio.charset.StandardCharsets.UTF_8

import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies.FrameStyle
import org.libprunus.ai.usage.Dimension
import org.libprunus.ai.usage.NormalizedUsage
import org.libprunus.ai.usage.Quantity
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonObject

final class ResponsesWire {
    static final int RECORDS = 64
    static final String EXAMPLE_URL = 'https://example.org/kites'
    static final List DELIVERIES = [Delivery.SINGLE, Delivery.STREAM]
    static final String RESPONSE_ID = 'reply'
    static final String ITEM_ID = 'item'
    static final long OUTPUT_TOKENS = 7L
    static final String ERROR_MESSAGE = 'The request was rejected.'
    static final Map SCHEMA = [type: 'object', properties: [tag: [type: 'string']], required: ['tag'], additionalProperties: false]

    static Map message(String text = ResponsesFixtures.RECORD_TEXT, Map changes = [:]) {
        ResponsesFixtures.message(text) + changes
    }

    static Map functionCall(String callId, Map changes = [:]) {
        [id: 'call-' + callId, type: 'function_call', status: 'completed', name: 'lookup', call_id: callId,
            arguments: '{"tag":"red"}'] + changes
    }

    static Map searchItem(String id, Map properties) {
        [type: 'web_search_call', id: id, status: 'completed'] + properties
    }

    static Map reply(Map changes = [:]) {
        ResponsesFixtures.envelope([usage: [output_tokens: OUTPUT_TOKENS]] + changes)
    }

    static String errorBody(Map named) {
        def body = ResponsesPeerReplies.error().message(ERROR_MESSAGE)
        if (named.type != null) {
            body.type(named.type as String)
        }
        if (named.code != null) {
            body.code(named.code as String)
        }
        body.build()
    }

    static PeerReply jsonReply(int status, String body, Map<String, List<String>> headers = [:]) {
        textReply(status: status, mediaType: 'application/json', body: body, headers: headers)
    }

    static PeerReply textReply(Map named) {
        def headers = ['Content-Type': [named.mediaType]] + (named.headers ?: [:])
        PeerReply.sized(named.status as int, headers, ResponsesFixtures.bytes(named.body as String))
    }

    static List<List> terminalRows(Map response, String terminal = 'response.completed') {
        [['response.created', [response: ResponsesFixtures.envelope(status: 'in_progress', output: [])]], [terminal, [response: response]]]
    }

    static List<List> completedRows(List<String> pieces = ['One ', 'record'], Map response = [:]) {
        def text = pieces.join()
        def position = [output_index: 0, item_id: ITEM_ID, content_index: 0]
        def item = [id: ITEM_ID, type: 'message', role: 'assistant']
        def rows = [
            ['response.created', [response: ResponsesFixtures.envelope(status: 'in_progress', output: [])]],
            ['response.output_item.added', [output_index: 0, item: item]],
            ['response.content_part.added', position + [part: ResponsesFixtures.outputText('')]]
        ]
        pieces.each { rows.add(['response.output_text.delta', position + [delta: it]]) }
        rows.addAll([
            ['response.output_text.done', position + [text: text]],
            ['response.content_part.done', position + [part: ResponsesFixtures.outputText(text)]],
            ['response.output_item.done', [output_index: 0, item: message(text)]],
            ['response.completed', [response: reply([output: [message(text)]] + response)]]
        ])
        rows
    }

    static String sse(List rows, FrameStyle style = FrameStyle.PLAIN) {
        rows.withIndex().collect { row, index ->
            row instanceof CharSequence ? row.toString()
                : ResponsesPeerReplies.frame(row.size() > 2 ? row[2] : index, row[0], ResponsesFixtures.json(row[1]) as JsonObject, style)
        }.join()
    }

    static List<Bytes> chunks(String wire, int size) {
        def bytes = wire.getBytes(UTF_8)
        (0..<bytes.length).step(size).collect { Bytes.copyOf(Arrays.copyOfRange(bytes, it, Math.min(it + size, bytes.length))) }
    }

    static ReceptionLimits limits(int records = RECORDS) {
        ReceptionLimits.builder().recordBytes(ResponsesFixtures.BUDGET).records(records).build()
    }

    static List<List> cross(List left, List rows) {
        def crossed = []
        for (Object first : left) {
            for (Object row : rows) {
                crossed.add([first] + row)
            }
        }
        crossed
    }

    static Long reported(NormalizedUsage usage, Dimension dimension) {
        def quantity = usage.quantity(dimension)
        quantity instanceof Quantity.Reported ? quantity.value() : null
    }
}
