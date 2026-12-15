package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.client.fixture.PeerReply.drop
import static org.libprunus.ai.client.fixture.PeerReply.json
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.response

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.identity.RemoteBatchId
import org.libprunus.ai.identity.RemoteFileId
import org.libprunus.ai.outcome.TransportEvidence
import org.libprunus.ai.protocol.BatchProtocol
import spock.lang.Specification

class BatchStatusSpec extends Specification {
    private static final RemoteFileId INPUT = new RemoteFileId(FILE)

    def "status stays unavailable for #defect without starting result settlement"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def batch = fixture.accepted()
        def other = new RemoteBatchId('other-container')
        def requests = switch (defect) {
            case StatusDefect.LOST_HEAD -> {
                fixture.enqueue(PeerRoute.get(STATUS_PATH), drop())
                yield 1
            }
            case StatusDefect.FOREIGN_PENDING, StatusDefect.FOREIGN_FAILED -> {
                fixture.protocol.statuses['foreign'] = defect == StatusDefect.FOREIGN_PENDING
                    ? new BatchProtocol.StatusResponse.Pending(other, INPUT)
                    : new BatchProtocol.StatusResponse.Failed(other, INPUT, TransportEvidence.builder().build())
                fixture.enqueue(PeerRoute.get(STATUS_PATH), json(response('foreign')))
                yield 1
            }
        }

        when:
        def outcome = client.status(batch, fixture.options())

        then:
        verifyAll {
            outcome == new BatchStatus.Unavailable()
            fixture.peer.requests().size() == requests
            fixture.authority.startCalls.get() == 0
            fixture.authority.committedReads().empty
            fixture.authority.committedWrites().empty
        }

        cleanup:
        fixture?.close()

        where:
        defect << StatusDefect.values()
    }

    private enum StatusDefect {
        LOST_HEAD, FOREIGN_PENDING, FOREIGN_FAILED
    }

    def "status projects only its exact container and reports #scenario without settling a member"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def batch = fixture.accepted()
        def evidence = TransportEvidence.builder().status(200).providerCode('remote-failed').build()
        fixture.protocol.statuses['status'] = switch (scenario) {
            case StatusScenario.PENDING -> new BatchProtocol.StatusResponse.Pending(batch.id(), INPUT)
            case StatusScenario.READY -> new BatchProtocol.StatusResponse.Ready(batch.id(), INPUT,
                Optional.of(fixture.exact()), Optional.of(fixture.exact(ERROR)))
            case StatusScenario.VERIFIED_EMPTY -> new BatchProtocol.StatusResponse.VerifiedEmpty(batch.id(), INPUT)
            case StatusScenario.FAILED -> new BatchProtocol.StatusResponse.Failed(batch.id(), INPUT, evidence)
            case StatusScenario.UNAVAILABLE -> new BatchProtocol.StatusResponse.Unavailable()
            case StatusScenario.FOREIGN_BATCH -> new BatchProtocol.StatusResponse.Ready(new RemoteBatchId('other-container'),
                INPUT, Optional.of(fixture.exact()), Optional.empty())
            case StatusScenario.FOREIGN_INPUT -> new BatchProtocol.StatusResponse.Pending(batch.id(),
                new RemoteFileId('other-file'))
        }
        fixture.enqueue(PeerRoute.get(STATUS_PATH), json(response('status')))

        when:
        def result = client.status(batch, fixture.options())

        then:
        verifyAll {
            result.class == type
            if (scenario == StatusScenario.READY) {
                assert result.objects() == [
                    fixture.object(batch.creation(), BatchObjectKind.RESULT, RESULT),
                    fixture.object(batch.creation(), BatchObjectKind.ERROR, ERROR)
                ]
            }
            if (scenario == StatusScenario.VERIFIED_EMPTY) {
                assert result.objects().isEmpty()
            }
            if (scenario == StatusScenario.FAILED) {
                assert result.evidence() == evidence
            }
            fixture.protocol.memberDecodes.empty
            fixture.authority.committedReads().empty
            fixture.authority.committedWrites().empty
            fixture.peer.requests()*.path() == [STATUS_PATH]
        }

        cleanup:
        fixture?.close()

        where:
        scenario                      || type
        StatusScenario.PENDING        || BatchStatus.Pending
        StatusScenario.READY          || BatchStatus.Ready
        StatusScenario.VERIFIED_EMPTY || BatchStatus.Ready
        StatusScenario.FAILED         || BatchStatus.Failed
        StatusScenario.UNAVAILABLE    || BatchStatus.Unavailable
        StatusScenario.FOREIGN_BATCH  || BatchStatus.Unavailable
        StatusScenario.FOREIGN_INPUT  || BatchStatus.Unavailable
    }

    def 'a ready status with no result or error locator is refused without a verified empty status'() {
        when:
        new BatchProtocol.StatusResponse.Ready(new RemoteBatchId(REMOTE_BATCH), INPUT,
            Optional.empty(), Optional.empty())

        then:
        thrown(IllegalArgumentException)
    }

    private enum StatusScenario {
        PENDING, READY, VERIFIED_EMPTY, FAILED, UNAVAILABLE, FOREIGN_BATCH, FOREIGN_INPUT
    }
}
