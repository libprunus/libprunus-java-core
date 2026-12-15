package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.client.fixture.PeerReply.ndjson
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.*
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.time.Duration
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerRoute
import spock.lang.Specification

class BatchResultAssociationIntegrationSpec extends Specification {
    def "reverse result and error rows associate to the original members"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def batch = fixture.accepted()
        def result = fixture.read(batch, [reservation: reserve('result')])
        def error = fixture.object(batch.creation(), BatchObjectKind.ERROR, ERROR)
        def failure = fixture.read(batch, [object: error, reservation: reserve('error')])
        def south = temporaryRefusal(new org.libprunus.ai.outcome.RetryAfter.Valid(Duration.ofSeconds(4)))
        def north = hardRefusal()
        fixture.protocol.outcomes.putAll([south: south, north: north])
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(row(SECOND, 'south')))
        fixture.enqueue(PeerRoute.get('/results/' + ERROR), ndjson(row(FIRST, 'north')))

        when:
        def resultPage = client.retrieve(result, fixture.options())
        fixture.protocol.resultIdentity = fixture.exact(ERROR)
        def errorPage = client.retrieve(failure, fixture.options())

        then:
        verifyAll {
            resultPage instanceof BatchRetrieval.Ended
            errorPage instanceof BatchRetrieval.Ended
            resultPage.page().members() == [new BatchMemberResult(new org.libprunus.ai.identity.CustomId(SECOND), south)]
            errorPage.page().members() == [new BatchMemberResult(new org.libprunus.ai.identity.CustomId(FIRST), north)]
            resultPage.page().checkpoint().object() == result.object()
            errorPage.page().checkpoint().object() == error
            batch.manifest().members()*.id()*.text() == [FIRST, SECOND]
            fixture.protocol.memberDecodes*.text() == [SECOND, FIRST]
            fixture.authority.startCalls.get() == 2
            fixture.peer.requests()*.path() == [RESULT_PATH, '/results/' + ERROR]
        }

        cleanup:
        fixture?.close()
    }

    def "a #scenario row is charged without producing a second authoritative member"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def read = fixture.read(fixture.accepted())
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.protocol.outcomes.putAll([answer: hardRefusal(),
            other: temporaryRefusal(new org.libprunus.ai.outcome.RetryAfter.Valid(Duration.ofSeconds(1)))])
        def response = row(FIRST) + extra
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(response))

        when:
        def outcome = client.retrieve(read, fixture.options())

        then:
        verifyAll {
            outcome instanceof BatchRetrieval.Ended
            outcome.page().used() == new RetrievalUsage(utf8(response).size(), 2)
            outcome.page().members()*.id()*.text() == authoritative
            outcome.page().conflicts()*.text() == conflicts
            outcome.page().lateMembers().empty
            fixture.protocol.memberDecodes*.text() == decodes
            fixture.authority.startCalls.get() == 1
            fixture.peer.requests()*.path() == [RESULT_PATH]
        }

        cleanup:
        fixture?.close()

        where:
        scenario    | extra                      || authoritative | conflicts | decodes
        'repeated'  | row(FIRST)                 || [FIRST]       | []        | [FIRST, FIRST]
        'unknown'   | row('unknown-member')     || [FIRST]       | []        | [FIRST]
        'missing ID' | '{"outcome":"answer"}\n' || [FIRST]       | []        | [FIRST]
        'conflict'  | row(FIRST, 'other')       || []            | [FIRST]   | [FIRST, FIRST]
    }
}
