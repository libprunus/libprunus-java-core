package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.client.fixture.PeerReply.ndjson

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerRoute
import spock.lang.Specification

class ReadReservationSpec extends Specification {
    private enum Binding { ATTEMPT, PERMIT, FENCE, AMOUNT }

    def "only a #decision conditional reservation decision opens an exact read"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open()
        def request = fixture.read(fixture.accepted(), [reservation: reserve('once', 200L, 2)])
        fixture.authority.readRefusal = decision == BatchReadStart.STARTED ? null : decision
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(''))

        when:
        def result = client.batch().retrieve(request, fixture.options())

        then:
        verifyAll {
            if (decision == BatchReadStart.STARTED) {
                assert result instanceof BatchRetrieval.Ended
                assert result.page().used() == new RetrievalUsage(0L, 0)
                def committed = fixture.authority.committedReads().first().reserved()
                assert committed.attempt() == new ReadAttemptId('attempt-once')
                assert committed.permit() == new ReadPermitId('permit-once')
                assert committed.fence() == new ReadFenceId('fence-once')
                assert committed.limit() == new RetrievalLimit(200L, 2)
                assert fixture.peer.requests()*.path() == [RESULT_PATH]
            } else {
                assert result == new BatchRetrieval.Unavailable()
                assert fixture.authority.committedReads().empty
                assert fixture.peer.requests().empty
            }
            fixture.authority.startCalls.get() == 1
            fixture.authority.committedWrites().empty
        }

        cleanup:
        fixture?.close()

        where:
        decision << BatchReadStart.values()
    }

    def "the authority refuses a changed #binding without spending the original reservation"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def batch = fixture.accepted()
        def request = fixture.read(batch, [reservation: reserve('bound')])
        fixture.authority.boundRead = request
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(''))
        def original = request.reserved()
        def replacement = ReadReservation.builder()
            .attempt(binding == Binding.ATTEMPT ? new ReadAttemptId('changed-attempt') : original.attempt())
            .permit(binding == Binding.PERMIT ? new ReadPermitId('changed-permit') : original.permit())
            .fence(binding == Binding.FENCE ? new ReadFenceId('changed-fence') : original.fence())
            .limit(binding == Binding.AMOUNT ?
                new RetrievalLimit(original.limit().bytes() + 1, original.limit().records()) : original.limit()).build()
        def altered = fixture.read(batch, [reservation: replacement, checkpoint: request.checkpoint()])

        when:
        def forbidden = client.retrieve(altered, fixture.options())
        def allowed = client.retrieve(request, fixture.options())

        then:
        verifyAll {
            forbidden == new BatchRetrieval.Unavailable()
            allowed instanceof BatchRetrieval.Ended
            allowed.page().checkpoint().object() == request.object()
            allowed.page().checkpoint().verifiedPrefix() == request.checkpoint().verifiedPrefix()
            allowed.page().members().empty
            fixture.authority.committedReads() == [request]
            fixture.peer.requests()*.path() == [RESULT_PATH]
        }

        cleanup:
        fixture?.close()

        where:
        binding << Binding.values()
    }
}
