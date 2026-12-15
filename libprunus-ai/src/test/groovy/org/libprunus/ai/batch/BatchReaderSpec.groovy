package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.client.fixture.PeerReply.drop
import static org.libprunus.ai.client.fixture.PeerReply.ndjson
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.hardRefusal
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.time.Duration
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.identity.RemoteFileId
import org.libprunus.ai.protocol.BatchProtocol
import spock.lang.Specification

class BatchReaderSpec extends Specification {
    private enum ResultIdentity {
        ORIGINAL_OBJECT, DIFFERENT_FILE, DIFFERENT_VERSION

        boolean matchesRequest() {
            return switch (this) {
                case ORIGINAL_OBJECT -> true
                case DIFFERENT_FILE, DIFFERENT_VERSION -> false
            }
        }
    }

    def "a retrieval with #head keeps its original checkpoint and publishes no member"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def read = fixture.read(fixture.accepted())
        fixture.protocol.resultIdentity = fixture.exact()
        def response = switch (head) {
            case ReadHead.DROPPED -> drop()
            case ReadHead.FAILED -> PeerReply.sized(404, ['Content-Type': ['application/x-ndjson']], utf8(row(FIRST)))
        }
        fixture.enqueue(PeerRoute.get(RESULT_PATH), response)

        when:
        def outcome = client.retrieve(read, fixture.options())

        then:
        outcome instanceof BatchRetrieval.Interrupted
        verifyAll {
            outcome.page().checkpoint().is(read.checkpoint())
            outcome.page().members().empty
            outcome.page().lateMembers().empty
            fixture.protocol.memberDecodes.empty
            fixture.authority.startCalls.get() == 1
            fixture.peer.requests().size() == 1
            fixture.peer.requests().first().path() == RESULT_PATH
        }

        cleanup:
        fixture?.close()

        where:
        head << ReadHead.values()
    }

    def "an immutable results locator matching the decoder admits the original row"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def accepted = fixture.accepted()
        def object = fixture.object(accepted.creation(), BatchObjectKind.RESULT, RESULT, new ObjectLocator.Immutable())
        def request = fixture.read(accepted, [object: object])
        def line = row(FIRST)
        fixture.protocol.resultIdentity = new BatchProtocol.ExactObject(new RemoteFileId(RESULT), new BatchProtocol.Locator.Immutable())
        fixture.protocol.outcomes['answer'] = hardRefusal()
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(line))

        when:
        def outcome = client.retrieve(request, fixture.options())

        then:
        outcome instanceof BatchRetrieval.Ended
        verifyAll {
            outcome.page().members().size() == 1
            outcome.page().members().first().id().text() == FIRST
            outcome.page().checkpoint().object() == object
            outcome.page().checkpoint().verifiedPrefix() == digest(utf8(line))
            outcome.page().lateMembers().empty
            fixture.authority.startCalls.get() == 1
            fixture.peer.requests().size() == 1
        }

        cleanup:
        fixture?.close()
    }

    def "a #prefix checkpoint never publishes a reread row as a new member"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def accepted = fixture.accepted()
        def object = fixture.object(accepted.creation(), BatchObjectKind.RESULT, RESULT)
        def originalRows = row(FIRST) + row(SECOND)
        def checkpoint = switch (prefix) {
            case ReadPrefix.WRONG_EMPTY -> new ReadCheckpoint(object, 0, digest(utf8('wrong-empty-prefix')))
            case ReadPrefix.VERIFIED_TWO -> new ReadCheckpoint(object, 2, digest(utf8(originalRows)))
        }
        def expectedBytes = switch (prefix) {
            case ReadPrefix.WRONG_EMPTY -> 0
            case ReadPrefix.VERIFIED_TWO -> utf8(originalRows).size()
        }
        def request = fixture.read(accepted, [checkpoint: checkpoint])
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.protocol.outcomes['answer'] = hardRefusal()
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(originalRows))

        when:
        def outcome = client.retrieve(request, fixture.options())

        then:
        outcome.class == type
        verifyAll {
            outcome.page().members().empty
            outcome.page().checkpoint().is(checkpoint)
            outcome.page().used() == new RetrievalUsage(expectedBytes, admitted)
            fixture.protocol.memberDecodes.empty
            fixture.authority.startCalls.get() == 1
            fixture.peer.requests().size() == 1
        }

        cleanup:
        fixture?.close()

        where:
        prefix                   || type                       | admitted
        ReadPrefix.WRONG_EMPTY   || BatchRetrieval.Interrupted | 0
        ReadPrefix.VERIFIED_TWO  || BatchRetrieval.Ended        | 2
    }

    private enum ReadHead {
        DROPPED, FAILED
    }

    private enum ReadPrefix {
        WRONG_EMPTY, VERIFIED_TWO
    }

    def "a record verified #scenario the result deadline preserves late evidence separately"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def read = fixture.read(fixture.accepted())
        def line = row(FIRST)
        fixture.protocol.outcomes['answer'] = hardRefusal()
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.protocol.onDecode = { fixture.clock.advance(verificationDelay) }
        fixture.clock.advance(RESULT_WINDOW.minusSeconds(1))
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(line))

        when:
        def result = client.retrieve(read, fixture.options())

        then:
        verifyAll {
            if (onTime) {
                assert result instanceof BatchRetrieval.Ended
                assert result.page().members()*.id()*.text() == [FIRST]
                assert result.page().lateMembers().empty
                assert result.page().checkpoint().recordsRead() == 1
            } else {
                assert result instanceof BatchRetrieval.Interrupted
                assert result.page().members().empty
                assert result.page().lateMembers()*.id()*.text() == [FIRST]
                assert result.page().checkpoint().recordsRead() == 0
            }
            result.page().used() == new RetrievalUsage(utf8(line).size(), 1)
            fixture.authority.committedReads() == [read]
            fixture.peer.requests()*.path() == [RESULT_PATH]
        }

        cleanup:
        fixture?.close()

        where:
        scenario       | verificationDelay            || onTime
        'before'       | Duration.ofMillis(999)       || true
        'at'           | Duration.ofSeconds(1)        || false
        'just after'   | Duration.ofMillis(1001)      || false
    }

    def "a peer response for the #identity publishes progress only for the exact object and version"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def request = fixture.read(fixture.accepted())
        def line = row(FIRST)
        fixture.protocol.outcomes['answer'] = hardRefusal()
        fixture.protocol.resultIdentity = fixture.exact(id, version)
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(line))

        when:
        def outcome = client.retrieve(request, fixture.options())

        then:
        verifyAll {
            if (identity.matchesRequest()) {
                assert outcome instanceof BatchRetrieval.Ended
                assert outcome.page().members()*.id()*.text() == [FIRST]
                assert outcome.page().checkpoint().recordsRead() == 1
                assert fixture.protocol.memberDecodes*.text() == [FIRST]
            } else {
                assert outcome instanceof BatchRetrieval.Interrupted
                assert outcome.page().members().empty
                assert outcome.page().checkpoint().recordsRead() == 0
                assert fixture.protocol.memberDecodes.empty
            }
            outcome.page().checkpoint().object() == request.object()
            fixture.peer.requests()*.path() == [RESULT_PATH]
            fixture.authority.startCalls.get() == 1
            fixture.authority.committedWrites().empty
        }

        cleanup:
        fixture?.close()

        where:
        identity                         | id               | version
        ResultIdentity.ORIGINAL_OBJECT    | RESULT           | VERSION
        ResultIdentity.DIFFERENT_FILE     | 'different-file' | VERSION
        ResultIdentity.DIFFERENT_VERSION  | RESULT           | 'different-version'
    }
}
