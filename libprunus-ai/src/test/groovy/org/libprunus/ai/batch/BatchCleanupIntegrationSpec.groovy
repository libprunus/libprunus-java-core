package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.WINDOW
import static org.libprunus.ai.batch.fixture.BatchTestData.originalAttempt
import static org.libprunus.ai.batch.fixture.BatchTestData.stageVariant
import static org.libprunus.ai.catalog.fixture.CatalogTestData.identity
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.time.Duration
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.ModelPeer
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.client.fixture.PeerScript
import org.libprunus.ai.clock.CallWindow
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.protocol.BatchProtocol
import org.libprunus.ai.protocol.fixture.BatchTestProtocol
import org.libprunus.ai.wire.FrozenRequest
import org.libprunus.ai.wire.HttpMethod
import spock.lang.Specification

class BatchCleanupIntegrationSpec extends Specification {
    private enum CleanupEvidence {
        UNDER_HOLD, FOREIGN_OBJECT, FOREIGN_EXCHANGE, LOST_REPLY, EMPTY_REPLY, PLAIN_NOT_FOUND,
        NEIGHBOR_ABSENT, CONFIRMATION_DENIED, CONFIRMATION_FAILED, ORIGINAL_ABSENT
    }
    private enum CannotStart { UNSUPPORTED_BY_PROFILE, NO_PROFILE, TOTAL_EXPIRED, START_EXPIRED }
    private enum Encoding { WRONG_METHOD, FAILED }

    def 'cleanup cannot reach the authority without an eligible profile and an open original window'() {
        given:
        def protocol = [maximumLookupPages: { 3 }] as BatchProtocol
        def fixture = setup == CannotStart.UNSUPPORTED_BY_PROFILE ? new BatchTestData(protocol: protocol) : new BatchTestData()
        def client = fixture.open().batch()
        def registered = fixture.file().cleanupTarget()
        def target = setup == CannotStart.NO_PROFILE ? fixture.object(
            stageVariant(registered.original(), [model: identity('neighbor', 'original')]),
            registered.kind(), registered.id(), registered.locator()) : registered
        def options = BatchOptions.builder().window(CallWindow.following {
            def remaining = CallWindow.Remaining.builder()
                .total(setup == CannotStart.TOTAL_EXPIRED ? Duration.ZERO : WINDOW)
            if (setup == CannotStart.START_EXPIRED) remaining.start(Duration.ZERO)
            remaining.build()
        }).build()
        def claims = []
        fixture.authority.delete = { object, exchange ->
            claims.add(object)
            Optional.empty()
        }

        when:
        def result = client.clean(target, options)

        then:
        verifyAll {
            result == BatchCleanup.State.UNAVAILABLE
            claims.empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        setup << CannotStart.values()
    }

    def 'cleanup refuses a profile that cannot encode the exact deletion request before opening an exchange'() {
        given:
        def fixture = new BatchTestData(protocol: new CleanupEncoder(defect))
        def client = fixture.open().batch()
        def target = fixture.file().cleanupTarget()
        def claims = []
        fixture.authority.delete = { object, exchange ->
            claims.add(object)
            Optional.empty()
        }

        when:
        def result = client.clean(target, fixture.options())

        then:
        verifyAll {
            result == BatchCleanup.State.UNAVAILABLE
            claims.empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        defect << Encoding.values()
    }

    def "cleanup uses the committed original handoff when #scenario"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def original = fixture.file().cleanupTarget()
        def path = "/delete/${original.id()}/${original.locator().version().text()}".toString()
        def restored = client.restore(client.saveCleanup(original), { bytes, purpose -> purpose == BatchRecoveryPurpose.CLEANUP })
        def proofs = []
        def claims = []
        fixture.authority.delete = { object, exchange ->
            claims.add(object)
            if (scenario == CleanupEvidence.UNDER_HOLD) return Optional.empty()
            Optional.of([
                object: { scenario == CleanupEvidence.FOREIGN_OBJECT ? fixture.file('other').cleanupTarget() : original },
                exchange: { scenario == CleanupEvidence.FOREIGN_EXCHANGE ? new ExchangeId('neighbor') : exchange },
                confirmAbsence: { bytes ->
                    proofs.add(BatchTestProtocol.text(bytes))
                    if (scenario == CleanupEvidence.CONFIRMATION_FAILED) throw new IllegalStateException('Evidence store unavailable')
                    scenario != CleanupEvidence.CONFIRMATION_DENIED
                }
            ] as BatchAttemptAuthority.DeletionHandoff)
        }
        def generation = scenario == CleanupEvidence.NEIGHBOR_ABSENT ? 'other-generation' : original.locator().version().text()
        def body = '{"absent":"' + original.id() + '","generation":"' + generation + '"}'
        if (sent) {
            fixture.enqueue(PeerRoute.delete(path), switch (scenario) {
                case CleanupEvidence.LOST_REPLY -> PeerReply.drop()
                case CleanupEvidence.EMPTY_REPLY -> PeerReply.json('')
                case CleanupEvidence.PLAIN_NOT_FOUND -> PeerReply.status(404, '{}')
                default -> PeerReply.json(body)
            })
        }

        when:
        def result = client.clean(restored.object(), fixture.options())

        then:
        verifyAll {
            result == expected
            claims == [original]
            fixture.peer.requests()*.method() == (sent ? ['DELETE'] : [])
            fixture.peer.requests()*.path() == (sent ? [path] : [])
            proofs == (exactProof ? [body] : [])
        }

        cleanup:
        fixture?.close()

        where:
        scenario                            | sent  || expected                       | exactProof
        CleanupEvidence.UNDER_HOLD          | false || BatchCleanup.State.UNAVAILABLE | false
        CleanupEvidence.FOREIGN_OBJECT      | false || BatchCleanup.State.UNAVAILABLE | false
        CleanupEvidence.FOREIGN_EXCHANGE    | false || BatchCleanup.State.UNAVAILABLE | false
        CleanupEvidence.LOST_REPLY          | true  || BatchCleanup.State.PENDING     | false
        CleanupEvidence.EMPTY_REPLY         | true  || BatchCleanup.State.PENDING     | false
        CleanupEvidence.PLAIN_NOT_FOUND     | true  || BatchCleanup.State.PENDING     | false
        CleanupEvidence.NEIGHBOR_ABSENT      | true  || BatchCleanup.State.PENDING     | false
        CleanupEvidence.CONFIRMATION_DENIED  | true  || BatchCleanup.State.PENDING     | true
        CleanupEvidence.CONFIRMATION_FAILED  | true  || BatchCleanup.State.PENDING     | true
        CleanupEvidence.ORIGINAL_ABSENT      | true  || BatchCleanup.State.VERIFIED    | true
    }

    def "cleanup of a target found by lookup and restored deletes the exact generation and #verdict a #acknowledgement acknowledgement"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def sent = originalAttempt(fixture.uploadStage(), 'claimed-upload')
        fixture.authority.consume(sent)
        fixture.protocol.lookups['page-1'] = {
            new BatchProtocol.LookupPage([fixture.match(sent)], Optional.empty(), fixture.bounds)
        }
        fixture.enqueue(PeerRoute.get('/lookup/1'), PeerReply.json(BatchTestProtocol.response('page-1')))
        def proofs = []
        def claims = []
        fixture.authority.delete = { object, exchange ->
            claims.add(object)
            Optional.of([object: { object }, exchange: { exchange },
                confirmAbsence: { bytes -> proofs.add(BatchTestProtocol.text(bytes)); true }]
                as BatchAttemptAuthority.DeletionHandoff)
        }

        when:
        def found = client.lookup(sent.original(), fixture.options())
        def target = found.object().file().cleanupTarget()
        def restored = client.restore(client.saveCleanup(target), { bytes, purpose -> purpose == BatchRecoveryPurpose.CLEANUP })
        def path = "/delete/${target.id()}/${target.locator().version().text()}".toString()
        def generation = exact ? target.locator().version().text() : 'neighbor-generation'
        def body = '{"absent":"' + target.id() + '","generation":"' + generation + '"}'
        fixture.enqueue(PeerRoute.delete(path), PeerReply.json(body))
        def result = client.clean(restored.object(), fixture.options())

        then:
        verifyAll {
            found instanceof BatchLookup.Found
            restored instanceof BatchRestoration.Cleanup
            restored.object() == target
            restored.object().original() == sent.original()
            result == expected
            claims == [target]
            fixture.peer.requests().size() == 2
            fixture.peer.requests().last().method() == 'DELETE'
            fixture.peer.requests()*.path() == ['/lookup/1', path]
            proofs == (exact ? [body] : [])
        }

        cleanup:
        fixture?.close()

        where:
        exact | acknowledgement  || expected                       | verdict
        true  | 'matching'       || BatchCleanup.State.VERIFIED    | 'verifies absence from'
        false | 'mismatched'     || BatchCleanup.State.PENDING     | 'leaves absence pending on'
    }

    def 'a cleanup redirect returns the original response without confirming absence or following the next hop'() {
        given:
        def fixture = new BatchTestData()
        def nextHop = ModelPeer.onLoopback(new PeerScript())
        def client = fixture.open().batch()
        def original = fixture.file().cleanupTarget()
        def proofs = []
        fixture.authority.delete = { object, exchange ->
            Optional.of([object: { object }, exchange: { exchange }, confirmAbsence: { proofs.add(it); true }]
                as BatchAttemptAuthority.DeletionHandoff)
        }
        def path = "/delete/${original.id()}/${original.locator().version().text()}".toString()
        String location = nextHop.origin().resolve('/neighbor').toString()
        fixture.enqueue(PeerRoute.delete(path), PeerReply.sized(307,
            ['Content-Type': ['application/json'], 'Location': [location]], utf8('{"move":true}')))

        when:
        def result = client.clean(original, fixture.options())

        then:
        result instanceof BatchCleanup.Redirected
        verifyAll {
            result.response().status() == 307
            result.response().body() == utf8('{"move":true}')
            fixture.peer.requests()*.path() == [path]
            nextHop.requests().empty
            proofs.empty
        }

        cleanup:
        try {
            fixture?.close()
        } finally {
            nextHop?.close()
        }
    }

    private static final class CleanupEncoder implements BatchProtocol.Disposal {
        @Delegate(interfaces = false) private final BatchTestProtocol protocol = new BatchTestProtocol()
        private final Encoding defect

        CleanupEncoder(Encoding defect) { this.defect = defect }

        FrozenRequest encodeCleanup(BatchProtocol.ExactObject object) {
            switch (defect) {
                case Encoding.WRONG_METHOD -> BatchTestProtocol.request(HttpMethod.POST, '/change')
                case Encoding.FAILED -> throw new IllegalStateException('Cannot encode the deletion request')
            }
        }
    }
}
