package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.client.fixture.PeerReply.json
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.response

import java.time.Duration
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.identity.RemoteBatchId
import org.libprunus.ai.protocol.BatchProtocol
import spock.lang.Specification

class AcceptanceTimingSpec extends Specification {
    def "lookup after lost acceptance acknowledgement keeps the first recorded local times"() {
        given:
        def fixture = new BatchTestData()
        def first = fixture.open()
        def creation = fixture.creationStage()
        def original = creation.fields().original()
        fixture.authority.loseAcceptanceAcknowledgement = true
        fixture.acceptWrite('/create')
        fixture.protocol.lookups['original'] = {
            new BatchProtocol.LookupPage([fixture.match(fixture.authority.committedWrites().first())],
                Optional.empty(), fixture.bounds)
        }
        fixture.enqueue(PeerRoute.get('/lookup/1'), json(response('original')))

        when:
        def unknown = first.batch().createFile(creation, fixture.options())
        closeSender(first)
        fixture.authority.loseAcceptanceAcknowledgement = false
        fixture.clock.advance(Duration.ofSeconds(30))
        def found = fixture.open().batch().lookup(original, fixture.options())

        then:
        unknown.outcome() instanceof BatchSubmission.Uncertain
        found instanceof BatchLookup.Found
        def batch = found.object().batch()
        verifyAll {
            batch.timing().acceptedAt() == NOW
            batch.timing().resultDeadline() == NOW.plus(RESULT_WINDOW)
            batch.id() == new RemoteBatchId(REMOTE_BATCH)
            batch.creation() == original
            fixture.authority.committedWrites()*.original() == [original]
            fixture.authority.committedReads().empty
            fixture.peer.requests()*.path() == ['/create', '/lookup/1']
        }

        cleanup:
        fixture?.close()
    }
}
