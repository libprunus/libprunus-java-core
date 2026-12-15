package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.client.fixture.PeerReply.json
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.response

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.identity.RemoteFileId
import org.libprunus.ai.protocol.BatchProtocol
import spock.lang.Specification

class BatchObjectSpec extends Specification {
    private enum LocatorKind {
        IMMUTABLE, VERSIONED

        BatchProtocol.Locator resolve(BatchTestData fixture) {
            switch (this) {
                case IMMUTABLE -> new BatchProtocol.Locator.Immutable()
                case VERSIONED -> fixture.exact().locator()
            }
        }
    }

    def "the original status binds a #locator target to the exact original object"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def batch = fixture.accepted()
        def reported = new BatchProtocol.ExactObject(new RemoteFileId(RESULT), locator.resolve(fixture))
        fixture.protocol.statuses['ready'] = new BatchProtocol.StatusResponse.Ready(batch.id(),
            new RemoteFileId(FILE), Optional.of(reported), Optional.empty())
        fixture.enqueue(PeerRoute.get(STATUS_PATH), json(response('ready')))

        when:
        def ready = client.status(batch, fixture.options())

        then:
        ready instanceof BatchStatus.Ready
        ready.objects().size() == 1
        def object = ready.objects().first()
        verifyAll {
            object.original() == batch.creation()
            object.kind() == BatchObjectKind.RESULT
            object.id() == RESULT
            object.locator() == expected
            object != fixture.object(batch.creation(), BatchObjectKind.RESULT, RESULT, 'other-generation')
            fixture.peer.requests()*.path() == [STATUS_PATH]
            fixture.authority.committedReads().empty
        }

        cleanup:
        fixture?.close()

        where:
        locator               || expected
        LocatorKind.IMMUTABLE || new ObjectLocator.Immutable()
        LocatorKind.VERSIONED || new ObjectLocator.Versioned(new ObjectVersion(VERSION))
    }
}
