package org.libprunus.ai.openai.responses

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.envelope
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.tool
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.*

import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.client.fixture.PeerGate
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.observation.PreviewObservation
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.ObserverBehavior
import org.libprunus.ai.openai.responses.fixture.PreviewRecorder
import org.libprunus.ai.openai.responses.fixture.ResponsesFixtures
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies.FrameStyle
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.outcome.ObservationProblem
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.usage.Dimension
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ResponsesStreamReceptionIntegrationSpec extends Specification {
    private static final List PIECES = ['North ', '🪁', ' kite']
    private static final String TEXT = 'North 🪁 kite'
    private static final int FIRST_DELTA = 3
    private static final int UNITS_PER_HEARTBEAT_EVENT = 2
    private static final Map POSITION = [output_index: 0, item_id: ITEM_ID, content_index: 0]
    private enum Framing { LF_WHOLE, CRLF_WHOLE, CR_WHOLE, LF_BYTE_BY_BYTE, CRLF_BYTE_BY_BYTE, CR_THREE_BYTES, LF_SEVEN_BYTES,
        MULTI_DATA_LINES, HEARTBEATS, UNNAMED_EVENTS }
    private enum Limit { TOO_MANY_RECORDS, RECORD_TOO_LARGE, WIRE_TOO_LARGE, DECODED_TOO_LARGE }
    private enum Break { GAP, REORDER, UNKNOWN_TYPE }
    private enum Invalid { BROKEN_JSON, BAD_UTF8 }

    private CloudResponsesHarness host
    private PeerGate previewGate
    private Thread gateReleaser

    def cleanup() {
        try {
            previewGate?.open()
            if (gateReleaser != null) {
                gateReleaser.interrupt()
                assert gateReleaser.join(ClientWindow.WAIT): 'Stopping the preview gate releaser'
            }
        } finally {
            host?.close()
        }
    }

    def 'one stream framed as #framing yields the same candidate and the same released preview text'() {
        given:
        host = new CloudResponsesHarness([delivery: Delivery.STREAM] + receptionFor(framing, completedRows(PIECES).size()))
        host.script.then(PeerReply.chunks('text/event-stream', chunks(sse(completedRows(PIECES), style(framing)), chunkSize(framing))))
        def preview = new PreviewRecorder()

        when:
        def result = host.prepareAndSend([:], [preview: preview.options()])
        def observed = preview.awaitTerminal()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text(TEXT))
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
            preview.releasedText() == TEXT
            !observed.empty
            observed.last() instanceof PreviewObservation.Ended
            host.peer.requests().size() == 1
        }

        where:
        framing << Framing.values().toList()
    }

    def 'a frame repeated verbatim is one business event: the candidate and the released text are not doubled'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        def parts = framesOf(completedRows(PIECES))
        parts.add(FIRST_DELTA, parts[FIRST_DELTA])
        host.script.then(PeerReply.events(parts.join()))
        def preview = new PreviewRecorder()

        when:
        def result = host.prepareAndSend([:], [preview: preview.options()])
        preview.awaitTerminal()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text(TEXT))
            preview.releasedText() == TEXT
        }
    }

    def 'a stream that exactly fills the record limit is received in full'() {
        given:
        def rows = completedRows(PIECES)
        host = new CloudResponsesHarness(delivery: Delivery.STREAM, reception: limits(rows.size()))
        host.script.then(PeerReply.events(sse(rows)))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text(TEXT))
            result.outcome().evidence().transport().problems().empty
        }
    }

    def 'reception limits count every wire record including a repeat: #limit'() {
        given:
        def rows = completedRows(PIECES)
        def parts = framesOf(rows)
        if (limit == Limit.TOO_MANY_RECORDS) {
            parts.add(FIRST_DELTA, parts[FIRST_DELTA])
        }
        def wire = parts.join()
        def total = wire.getBytes(UTF_8).length
        host = new CloudResponsesHarness(delivery: Delivery.STREAM, reception: limitsFor(limit, rows.size(), total))
        host.script.then(PeerReply.events(wire))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Uncertain
            result.outcome().evidence().transport().problems().contains(ObservationProblem.RECEIVE_LIMIT)
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == null
        }

        where:
        limit << Limit.values().toList()
    }

    def 'a last frame the stream ends in the middle of is never committed so no terminal settles'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        host.script.then(PeerReply.events(sse(completedRows(PIECES)).dropRight(1)))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Uncertain
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == null
            host.peer.requests().size() == 1
        }
    }

    def 'strict JSON failure and invalid UTF-8 on #delivery are invalid responses and settle nothing: #invalid'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(invalidReply(delivery, invalid))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Uncertain
            result.outcome().evidence().transport().problems().contains(ObservationProblem.RESPONSE_INVALID)
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == null
            host.peer.requests().size() == 1
        }

        where:
        [delivery, invalid] << [DELIVERIES, Invalid.values().toList()].combinations()
    }

    def 'a consistent self-contained terminal settles after the preview broke by #broken and a clean increment after the break stays unreleased'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        def preview = new PreviewRecorder()
        host.script.then(gatedStream(brokenStream(broken), preview))

        when:
        def result = host.prepareAndSend([:], [preview: preview.options()])
        def observed = preview.awaitTerminal()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text('North kite available'))
            preview.releasedText() == 'North '
            !observed.empty
            observed.last() instanceof PreviewObservation.Interrupted
            host.peer.requests().size() == 1
        }

        where:
        broken << Break.values().toList()
    }

    def 'a mid-stream same-sequence conflict stops the preview and the consistent terminal still settles the answer'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        def parts = framesOf(completedRows(['North ', 'kite', ' available']))
        parts.add(FIRST_DELTA + 1, sse([['response.output_text.delta', POSITION + [delta: 'other'], FIRST_DELTA]]))
        def preview = new PreviewRecorder()
        host.script.then(gatedStream(parts.join(), preview))

        when:
        def result = host.prepareAndSend([:], [preview: preview.options()])
        def observed = preview.awaitTerminal()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text('North kite available'))
            preview.releasedText() == 'North '
            !observed.empty
            observed.last() instanceof PreviewObservation.Interrupted
        }
    }

    def 'two terminals sharing one sequence with different bodies settle no success'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        def parts = framesOf(completedRows(['North ', 'kite', ' available']))
        parts.add(sse([['response.completed', [response: reply(output: [message('conflicting')])], parts.size() - 1]]))
        host.script.then(PeerReply.events(parts.join()))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Uncertain
            !(result.outcome() instanceof CallOutcome.Answered)
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == null
            host.peer.requests().size() == 1
        }
    }

    def 'a scan holding back its last character flushes it at a normal end'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        host.script.then(PeerReply.events(sse(completedRows(['North ', 'kite']))))
        def preview = new PreviewRecorder()

        when:
        def result = host.prepareAndSend([:], [preview: preview.options(PreviewRecorder.Scan.HOLD_LAST_CHARACTER)])
        def observed = preview.awaitTerminal()

        then:
        verifyAll {
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text('North kite'))
            preview.releasedText() == 'North kite'
            observed.last() instanceof PreviewObservation.Ended
        }
    }

    def 'a scan holding back its last character never releases it once the preview broke'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        def preview = new PreviewRecorder()
        host.script.then(gatedStream(withGap(completedRows(['North ', 'kite'])), preview))

        when:
        def result = host.prepareAndSend([:], [preview: preview.options(PreviewRecorder.Scan.HOLD_LAST_CHARACTER)])
        def observed = preview.awaitTerminal()

        then:
        verifyAll {
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text('North kite'))
            preview.releasedText() == 'North'
            observed.last() instanceof PreviewObservation.Interrupted
        }
    }

    def 'function arguments and reasoning text produce no preview while the call group still settles'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        def call = functionCall('first')
        def rows = [
            ['response.created', [response: envelope(status: 'in_progress', output: [])]],
            ['response.output_item.added', [output_index: 0, item: call + [arguments: '', status: 'in_progress']]],
            ['response.function_call_arguments.delta', [output_index: 0, item_id: call.id, delta: '{"tag":']],
            ['response.reasoning_summary_text.delta', [output_index: 1, item_id: 'thought', summary_index: 0, delta: 'private reasoning']],
            ['response.function_call_arguments.delta', [output_index: 0, item_id: call.id, delta: '"red"}']],
            ['response.function_call_arguments.done', [output_index: 0, item_id: call.id, arguments: '{"tag":"red"}']],
            ['response.output_item.done', [output_index: 0, item: call]],
            ['response.completed', [response: reply(output: [call])]]
        ]
        host.script.then(PeerReply.events(sse(rows)))
        def preview = new PreviewRecorder()

        when:
        def result = host.prepareAndSend([offer: new ToolOffer.Offered([tool()], ToolSelectionMode.SINGLE)], [preview: preview.options()])
        def observed = preview.awaitTerminal()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.ToolCalls
            !observed.empty
            observed.every { !(it instanceof PreviewObservation.Released) }
            preview.releasedText() == ''
        }
    }

    def 'a scanner stop ends the preview after the text it released but not the exchange'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        host.script.then(PeerReply.events(sse(completedRows(PIECES))))
        def preview = new PreviewRecorder()

        when:
        def result = host.prepareAndSend([:], [preview: preview.options(PreviewRecorder.Scan.STOP_AT_KITE)])
        def observed = preview.awaitTerminal()

        then:
        verifyAll {
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text(TEXT))
            preview.releasedText() == 'North 🪁'
            observed.last() instanceof PreviewObservation.ScanStopped
            host.peer.requests().size() == 1
        }
    }

    def 'an observer that leaves during the stream cannot cause a second dispatch or change the outcome'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        host.script.then(PeerReply.events(sse(completedRows(PIECES))))
        def preview = new PreviewRecorder(ObserverBehavior.LEAVES_ON_FIRST_OBSERVATION)

        when:
        def result = host.prepareAndSend([:], [preview: preview.options()])
        preview.awaitRelease()

        then:
        verifyAll {
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text(TEXT))
            reported(result.outcome().evidence().usage(), Dimension.OUTPUT) == OUTPUT_TOKENS
            host.peer.requests().size() == 1
        }
    }

    def 'a connection lost after the complete terminal is an uncertain execution with the verified status and no candidate'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        host.script.then(PeerReply.interrupted('text/event-stream', chunks(sse(completedRows(PIECES)), 64)))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Uncertain
            !(result.outcome() instanceof CallOutcome.Answered)
            result.outcome().evidence().transport().status() == Optional.of(200)
            host.peer.requests().size() == 1
        }
    }

    def 'the same bytes with a normal end settle as a candidate'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        host.script.then(PeerReply.chunks('text/event-stream', chunks(sse(completedRows(PIECES)), 64)))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text(TEXT))
        }
    }

    /** Withholds everything after the first delta until the preview has released it, so the break always arrives after the release. */
    private PeerReply gatedStream(String wire, PreviewRecorder preview) {
        previewGate = new PeerGate()
        def end = wire.indexOf('\n\n', wire.indexOf('"delta":"North "')) + 2
        gateReleaser = Thread.start {
            try {
                preview.awaitRelease()
                previewGate.open()
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt()
            }
        }
        PeerReply.gated(previewGate).mediaType('text/event-stream').before([ResponsesFixtures.bytes(wire.substring(0, end))])
            .after([ResponsesFixtures.bytes(wire.substring(end))]).build()
    }

    private static Map receptionFor(Framing framing, int events) {
        framing == Framing.HEARTBEATS ? [reception: limits(events * UNITS_PER_HEARTBEAT_EVENT)] : [:]
    }

    private static FrameStyle style(Framing framing) {
        switch (framing) {
            case Framing.CRLF_WHOLE, Framing.CRLF_BYTE_BY_BYTE -> FrameStyle.CRLF
            case Framing.CR_WHOLE, Framing.CR_THREE_BYTES -> FrameStyle.CR
            case Framing.MULTI_DATA_LINES -> FrameStyle.MULTI_DATA_LINES
            case Framing.HEARTBEATS -> FrameStyle.HEARTBEAT_FIRST
            case Framing.UNNAMED_EVENTS -> FrameStyle.UNNAMED_EVENTS
            case Framing.LF_WHOLE, Framing.LF_BYTE_BY_BYTE, Framing.LF_SEVEN_BYTES -> FrameStyle.PLAIN
        }
    }

    private static int chunkSize(Framing framing) {
        switch (framing) {
            case Framing.LF_BYTE_BY_BYTE, Framing.CRLF_BYTE_BY_BYTE -> 1
            case Framing.CR_THREE_BYTES -> 3
            case Framing.LF_SEVEN_BYTES -> 7
            case Framing.LF_WHOLE, Framing.CRLF_WHOLE, Framing.CR_WHOLE, Framing.MULTI_DATA_LINES, Framing.HEARTBEATS,
                Framing.UNNAMED_EVENTS -> Integer.MAX_VALUE
        }
    }

    private static List<String> framesOf(List rows) {
        rows.withIndex().collect { row, index -> sse([[row[0], row[1], index]]) }
    }

    private static ReceptionLimits limitsFor(Limit limit, int records, int total) {
        def builder = ReceptionLimits.builder().recordBytes(Math.min(ResponsesFixtures.BUDGET, total - 1)).records(RECORDS)
        switch (limit) {
            case Limit.TOO_MANY_RECORDS -> builder.records(records)
            case Limit.RECORD_TOO_LARGE -> builder.recordBytes(256)
            case Limit.WIRE_TOO_LARGE -> builder.wireBytes(total - 1)
            case Limit.DECODED_TOO_LARGE -> builder.decodedBytes(total - 1)
        }
        builder.build()
    }

    private static String brokenStream(Break scenario) {
        def rows = completedRows(['North ', 'kite', ' available'])
        switch (scenario) {
            case Break.GAP -> withGap(rows)
            case Break.REORDER -> {
                def parts = framesOf(rows)
                Collections.swap(parts, FIRST_DELTA + 1, FIRST_DELTA + 2)
                parts.join()
            }
            case Break.UNKNOWN_TYPE -> {
                rows.add(FIRST_DELTA + 1, ['response.unrecognized', [:]])
                sse(rows)
            }
        }
    }

    private static String withGap(List rows) {
        rows.withIndex().collect { row, index -> sse([[row[0], row[1], index < FIRST_DELTA + 1 ? index : index + 1]]) }.join()
    }

    private static PeerReply invalidReply(Delivery delivery, Invalid invalid) {
        def head = delivery == Delivery.STREAM ? '{"sequence_number":0,"type":"response.created","v":"' : '{"object":"response","v":"'
        def body = new ByteArrayOutputStream()
        body.write(head.getBytes(UTF_8))
        if (invalid == Invalid.BAD_UTF8) {
            body.write(0xFF)
            body.write('"}'.getBytes(UTF_8))
        }
        if (delivery == Delivery.STREAM) {
            def framed = new ByteArrayOutputStream()
            framed.write('data: '.getBytes(UTF_8))
            framed.write(body.toByteArray())
            framed.write('\n\n'.getBytes(UTF_8))
            return PeerReply.chunks('text/event-stream', [Bytes.copyOf(framed.toByteArray())])
        }
        PeerReply.sized(200, ['Content-Type': ['application/json']], Bytes.copyOf(body.toByteArray()))
    }
}
