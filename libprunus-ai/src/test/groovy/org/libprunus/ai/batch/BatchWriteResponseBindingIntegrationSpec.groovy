package org.libprunus.ai.batch

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.response
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.temporaryRefusal
import static org.libprunus.ai.request.fixture.RequestTestData.utf8
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.ACCEPT
import static org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition.STOP

import java.time.Duration
import java.time.Instant
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.outcome.ReceivedHeaders
import org.libprunus.ai.outcome.RetryAfter
import org.libprunus.ai.protocol.BatchProtocol
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.wire.ReceiveBoundary
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class BatchWriteResponseBindingIntegrationSpec extends Specification {
    def '#stageKind accepts a temporary refusal only with the status and delay of its physical response'() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def stage = switch (stageKind) {
            case BatchStageKind.UPLOAD -> fixture.uploadStage()
            case BatchStageKind.FILE_CREATION -> fixture.creationStage()
        }
        def path = switch (stageKind) {
            case BatchStageKind.UPLOAD -> '/upload'
            case BatchStageKind.FILE_CREATION -> '/create'
        }
        def delay = new RetryAfter.Valid(Duration.ofSeconds(7))
        fixture.protocol.writes['reply'] = { original, head ->
            new BatchProtocol.WriteResponse.TurnedAway(temporaryRefusal(delay))
        }
        fixture.enqueue(PeerRoute.post(path), PeerReply.sized(status,
            ['Content-Type': ['application/json'], 'Retry-After': [seconds.toString()]], utf8(response('reply'))))

        when:
        def result = switch (stageKind) {
            case BatchStageKind.UPLOAD -> client.upload(stage, fixture.options())
            case BatchStageKind.FILE_CREATION -> client.createFile(stage, fixture.options())
        }

        then:
        verifyAll {
            result.outcome().class == expected
            fixture.authority.committedWrites()*.original() == [stage.fields().original()]
            fixture.peer.requests()*.path() == [path]
            fixture.authority.acceptanceCalls.get() == 0
        }

        cleanup:
        fixture?.close()

        where:
        [stageKind, status, seconds, expected] << BatchStageKind.values().collectMany { kind ->
            [[kind, 429, 7, BatchSubmission.TurnedAway], [kind, 403, 7, BatchSubmission.Uncertain],
             [kind, 429, 8, BatchSubmission.Uncertain]]
        }
    }

    def 'the control receiver discards its body and stops on an extra #extra after one complete reply'() {
        given:
        def receiver = new BatchExchange.ControlResponse()
        def limits = ReceptionLimits.builder().build()
        def head = TransportExchange.ResponseHead.builder(PROFILE).headers(ReceivedHeaders.builder(limits).build())
            .status(200).observedAt(Instant.EPOCH).build()
        def records = []
        def boundary = ReceiveBoundary.open(ReceiveBoundary.Format.JSON, limits) { record ->
            records.add(record)
            ACCEPT
        }
        boundary.acceptWire(Bytes.copyOf('{}'.getBytes(UTF_8)).asReadOnlyBuffer(), boundary::acceptDecoded)
        boundary.finish()
        assert records.size() == 1
        assert receiver.head(head) == ACCEPT
        assert receiver.record(records.first()) == ACCEPT

        when:
        def disposition = switch (extra) {
            case Extra.HEAD -> receiver.head(head)
            case Extra.BODY -> receiver.record(records.first())
        }

        then:
        verifyAll {
            disposition == STOP
            receiver.body.size() == 0
            receiver.head == null
        }

        where:
        extra << Extra.values()
    }

    private enum Extra { HEAD, BODY }
}
