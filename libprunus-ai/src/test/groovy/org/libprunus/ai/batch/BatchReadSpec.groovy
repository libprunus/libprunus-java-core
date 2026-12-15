package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.client.fixture.PeerReply.ndjson

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerRoute
import spock.lang.Specification

class BatchReadSpec extends Specification {
    def "a batch read can start only before the fixed original result deadline at #scenario"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def accepted = fixture.accepted()
        def request = fixture.read(accepted)
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(''))
        fixture.clock.advance(elapsed)

        when:
        def result = client.retrieve(request, fixture.options())

        then:
        verifyAll {
            request.batch().creation() == accepted.creation()
            request.resultDeadline() == NOW.plus(RESULT_WINDOW)
            if (before) {
                assert result instanceof BatchRetrieval.Ended
                assert fixture.authority.committedReads() == [request]
                assert fixture.peer.requests()*.path() == [RESULT_PATH]
            } else {
                assert result == new BatchRetrieval.Unavailable()
                assert fixture.authority.startCalls.get() == 0
                assert fixture.peer.requests().empty
            }
        }

        cleanup:
        fixture?.close()

        where:
        scenario          | elapsed                             || before
        'before deadline' | RESULT_WINDOW.minusSeconds(1)       || true
        'at deadline'     | RESULT_WINDOW                       || false
        'after deadline'  | RESULT_WINDOW.plusNanos(1)          || false
    }
}
