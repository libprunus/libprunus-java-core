package org.libprunus.ai.batch

import static org.libprunus.ai.client.fixture.PeerReply.drop
import static org.libprunus.ai.outcome.HandoffStopReason.BATCH_ATTEMPT_CONSUMPTION_CLOSED
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.*
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.time.Duration
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.RetryAfter
import org.libprunus.ai.protocol.BatchProtocol
import spock.lang.Specification

class BatchRetryIntegrationSpec extends Specification {
    private enum Entry {
        UPLOAD('/upload'), CREATE_FILE('/create')

        final String path

        Entry(String path) { this.path = path }

        BatchWriteResult submit(BatchClient client, FrozenBatchStage stage, BatchOptions options) {
            switch (this) {
                case UPLOAD: return client.upload(stage, options)
                case CREATE_FILE: return client.createFile(stage, options)
            }
            throw new AssertionError(this)
        }
    }

    private enum ResponseKind { TEMPORARY, HARD, UNKNOWN }

    def "#entry retains its original #responseKind outcome without a second write"() {
        given:
        def fixture = new BatchTestData()
        def first = fixture.open().batch()
        def fresh = fixture.open().batch()
        def path = entry.path
        def stage = switch (entry) {
            case Entry.UPLOAD -> fixture.uploadStage()
            case Entry.CREATE_FILE -> fixture.creationStage()
        }
        def delay = new RetryAfter.Valid(Duration.ofSeconds(7))
        def hard = hardRefusal()
        fixture.protocol.writes['temporary'] = { operation, head ->
            new BatchProtocol.WriteResponse.TurnedAway(temporaryRefusal(delay))
        }
        fixture.protocol.writes['hard'] = { operation, head -> new BatchProtocol.WriteResponse.Refused(hard) }
        def reply = switch (responseKind) {
            case ResponseKind.TEMPORARY -> PeerReply.sized(429, ['Content-Type': ['application/json'], 'Retry-After': ['7']], utf8(response('temporary')))
            case ResponseKind.HARD -> PeerReply.sized(403, ['Content-Type': ['application/json']], utf8(response('hard')))
            case ResponseKind.UNKNOWN -> droppedAfterProof(fixture, path)
        }
        def expectedDetail = switch (responseKind) {
            case ResponseKind.TEMPORARY -> delay
            case ResponseKind.HARD -> hard
            case ResponseKind.UNKNOWN -> null
        }
        fixture.enqueue(PeerRoute.post(path), reply)

        when:
        def original = entry.submit(first, stage, fixture.options())
        def repeat = entry.submit(fresh, stage, fixture.options())
        def observedDetail = switch (responseKind) {
            case ResponseKind.TEMPORARY -> original.outcome().refusal().delay()
            case ResponseKind.HARD -> original.outcome().refusal()
            case ResponseKind.UNKNOWN -> null
        }

        then:
        verifyAll {
            original.outcome().class == outcome
            original.handoff() instanceof HandoffEvidence.Proven
            original.handoff().exchange() == fixture.authority.committedWrites().first().exchange()
            observedDetail == expectedDetail
            repeat.outcome() == new BatchSubmission.StoppedBeforeHandoff(BATCH_ATTEMPT_CONSUMPTION_CLOSED)
            repeat.handoff() == new HandoffEvidence.Unproven()
            fixture.authority.committedWrites()*.original() == [stage.fields().original()]
            fixture.peer.requests()*.path() == [path]
        }

        cleanup:
        fixture?.close()

        where:
        [entry, responseKind, outcome] << Entry.values().collectMany { entry ->
            [[entry, ResponseKind.TEMPORARY, BatchSubmission.TurnedAway], [entry, ResponseKind.HARD, BatchSubmission.Refused],
             [entry, ResponseKind.UNKNOWN, BatchSubmission.Uncertain]]
        }
    }

    private static PeerReply droppedAfterProof(BatchTestData fixture, String path) {
        fixture.beforeReply(PeerRoute.post(path)) { fixture.proveFirstWrite(fixture.authority.committedWrites().first()) }
        drop()
    }
}
