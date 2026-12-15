package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.client.fixture.PeerReply.ndjson
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerRoute
import spock.lang.Specification

class ReadCheckpointSpec extends Specification {
    def "verified empty EOF preserves the starting checkpoint of the exact object"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def batch = fixture.accepted()
        def object = fixture.object(batch.creation(), BatchObjectKind.RESULT, RESULT)
        def start = ReadCheckpoint.beginning(object)
        def request = fixture.read(batch, [object: object, checkpoint: start])
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(''))

        when:
        def ended = client.retrieve(request, fixture.options())

        then:
        ended instanceof BatchRetrieval.Ended
        verifyAll {
            start.object() == object
            start.recordsRead() == 0
            start.verifiedPrefix() == digest(utf8(''))
            ended.page().checkpoint().object() == object
            ended.page().checkpoint().recordsRead() == 0
            ended.page().checkpoint().verifiedPrefix() == start.verifiedPrefix()
            ended.page().used() == new RetrievalUsage(0L, 0)
            ended.page().members().empty
            fixture.peer.requests()*.path() == [RESULT_PATH]
        }

        cleanup:
        fixture?.close()
    }
}
