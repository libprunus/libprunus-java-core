package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.client.fixture.PeerReply.drop
import static org.libprunus.ai.client.fixture.PeerReply.json
import static org.libprunus.ai.client.fixture.PeerReply.ndjson
import static org.libprunus.ai.credential.fixture.FixtureWorkers.race
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.hardRefusal
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.response
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.protocol.BatchProtocol
import spock.lang.Specification

class BatchRetrievalIntegrationSpec extends Specification {
    private enum Prefix { INTACT, ALTERED }

    def "two clients using one read permit produce exactly one GET"() {
        given:
        def fixture = new BatchTestData()
        def first = fixture.open().batch()
        def second = fixture.open().batch()
        def batch = fixture.accepted()
        def reservation = reserve('race')
        def request = fixture.read(batch, [reservation: reservation])
        fixture.authority.readBarrier = new CyclicBarrier(2)
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(''))

        when:
        def results = race([
            { first.retrieve(request, fixture.options()) } as Callable,
            { second.retrieve(fixture.read(batch, [reservation: reservation]), fixture.options()) } as Callable
        ])

        then:
        verifyAll {
            results.count { it instanceof BatchRetrieval.Ended } == 1
            results.count(new BatchRetrieval.Unavailable()) == 1
            fixture.peer.requests()*.method() == ['GET']
            fixture.peer.requests()*.path() == [RESULT_PATH]
            fixture.authority.committedReads()*.reserved()*.permit() == [reservation.permit()]
            fixture.authority.startCalls.get() == 2
            fixture.authority.committedWrites().empty
        }

        cleanup:
        fixture?.close()
    }

    def "lost read-start acknowledgement leaves the original permit spent and a new permit can read"() {
        given:
        def fixture = new BatchTestData()
        def old = fixture.open()
        def batch = fixture.accepted()
        def request = fixture.read(batch)
        fixture.authority.loseReadAcknowledgement = true
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(''))

        when:
        def uncertain = old.batch().retrieve(request, fixture.options())
        closeSender(old)
        fixture.authority.loseReadAcknowledgement = false
        def fresh = fixture.open().batch()
        def replay = fresh.retrieve(fixture.read(batch, [reservation: request.reserved()]), fixture.options())
        def renewed = fresh.retrieve(fixture.read(batch, [reservation: reserve('new')]), fixture.options())

        then:
        verifyAll {
            uncertain == new BatchRetrieval.Unavailable()
            replay == new BatchRetrieval.Unavailable()
            renewed instanceof BatchRetrieval.Ended
            renewed.page().used() == new RetrievalUsage(0L, 0)
            renewed.page().checkpoint().recordsRead() == 0
            fixture.peer.requests()*.path() == [RESULT_PATH]
            fixture.authority.committedReads()*.reserved()*.permit()*.text() == ['permit-17', 'permit-new']
            fixture.authority.committedWrites().empty
        }

        cleanup:
        fixture?.close()
    }

    def "repeated interruptions before the first record spend each fresh permit once, keep progress, refuse replay and then exhaust the record budget"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def batch = fixture.accepted()
        def reads = ['first', 'second', 'third'].collect { fixture.read(batch, [reservation: reserve(it)]) }
        def records = [row(FIRST), row(SECOND)]
        def exhaustion = fixture.read(batch, [reservation: reserve('last', utf8(records.join()).size() + 1L, 1)])
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.protocol.outcomes['answer'] = hardRefusal()
        3.times { fixture.enqueue(PeerRoute.get(RESULT_PATH), drop()) }
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjsonChunks(records.join()))

        when:
        def interrupted = reads.collect { client.retrieve(it, fixture.options()) }
        def replay = client.retrieve(reads.first(), fixture.options())
        def exhausted = client.retrieve(exhaustion, fixture.options())

        then:
        def started = fixture.authority.committedReads()
        verifyAll {
            interrupted.size() == reads.size()
            interrupted.every { it instanceof BatchRetrieval.Interrupted }
            interrupted.every { it.page().members().empty }
            interrupted.every { it.page().used().records() == 0 }
            interrupted.every { it.page().checkpoint().recordsRead() == 0 }
            interrupted.every { it.page().checkpoint().verifiedPrefix() == reads.first().checkpoint().verifiedPrefix() }
            interrupted.every { it.page().checkpoint().object() == reads.first().object() }
            replay == new BatchRetrieval.Unavailable()
            exhausted instanceof BatchRetrieval.BudgetExhausted
            exhausted.page().members()*.id()*.text() == [FIRST]
            exhausted.page().checkpoint().recordsRead() == 1
            exhausted.page().checkpoint().object() == exhaustion.object()
            started*.reserved()*.permit()*.text() == ['permit-first', 'permit-second', 'permit-third', 'permit-last']
            started.every { it.batch().id() == batch.id() && it.object() == exhaustion.object() }
            fixture.authority.startCalls.get() == 5
            fixture.peer.requests()*.method() == ['GET'] * 4
            fixture.peer.requests()*.path() == [RESULT_PATH] * 4
            fixture.authority.committedWrites().empty
        }

        cleanup:
        fixture?.close()
    }

    def "lookup stops before the third page when the page budget is two, with a #pages-page control"() {
        given:
        def fixture = new BatchTestData(pages: pages)
        def original = sentUpload(fixture)
        def client = fixture.open().batch()
        lookupPage(fixture, 1, [], '2')
        lookupPage(fixture, 2, [], '3')
        lookupPage(fixture, 3, [fixture.match(original)], null)

        when:
        def result = client.lookup(original.original(), fixture.options())

        then:
        verifyAll {
            if (pages == 3) {
                assert result instanceof BatchLookup.Found
                assert result.object().file().submissionProof().exchange() == original.exchange()
            } else {
                assert result == new BatchLookup.Uncertain()
            }
            fixture.peer.requests()*.path() == (1..pages).collect { '/lookup/' + it }
            fixture.protocol.lookupRequests*.original() == [Optional.of(original.exchange())] * pages
            fixture.authority.committedWrites() == [original]
            fixture.authority.acceptanceCalls.get() == 0
        }

        cleanup:
        fixture?.close()

        where:
        pages << [2, 3]
    }

    def "a remaining page is skipped at the original window deadline for #time"() {
        given:
        def fixture = new BatchTestData()
        def original = sentUpload(fixture)
        def client = fixture.open().batch()
        lookupPage(fixture, 1, [], '2', { fixture.clock.advance(elapsed) })
        lookupPage(fixture, 2, [fixture.match(original)], null)

        when:
        def result = client.lookup(original.original(), fixture.options())

        then:
        verifyAll {
            if (requests == 2) {
                assert result instanceof BatchLookup.Found
                assert result.object().file().id().text() == FILE
            } else {
                assert result == new BatchLookup.Uncertain()
            }
            fixture.peer.requests()*.path() == (1..requests).collect { '/lookup/' + it }
            fixture.authority.committedWrites() == [original]
        }

        cleanup:
        fixture?.close()

        where:
        time           | elapsed                        || requests
        'before'       | WINDOW.dividedBy(2)              || 2
        'at deadline'  | WINDOW                         || 1
    }

    def "rereading the original prefix charges reread bytes before adopting the suffix for #prefix"() {
        given:
        def fixture = new BatchTestData()
        def first = fixture.open()
        def batch = fixture.accepted()
        def originalLine = row(FIRST)
        def updatedLine = row(SECOND)
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.protocol.outcomes['answer'] = hardRefusal()
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(originalLine))
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(originalLine + updatedLine))

        when:
        def start = first.batch().retrieve(fixture.read(batch), fixture.options())
        def confirmed = start.page().checkpoint()
        def checkpoint = switch (prefix) {
            case Prefix.INTACT -> confirmed
            case Prefix.ALTERED -> new ReadCheckpoint(confirmed.object(), confirmed.recordsRead(), digest(utf8('changed original prefix')))
        }
        closeSender(first)
        def fresh = fixture.open().batch()
        def resumed = fresh.retrieve(fixture.read(batch, [checkpoint: checkpoint, reservation: reserve('resume')]), fixture.options())

        then:
        verifyAll {
            start instanceof BatchRetrieval.Ended
            confirmed.recordsRead() == 1
            switch (prefix) {
                case Prefix.INTACT:
                    assert resumed instanceof BatchRetrieval.Ended
                    assert resumed.page().members()*.id()*.text() == [SECOND]
                    assert resumed.page().checkpoint().recordsRead() == 2
                    break
                case Prefix.ALTERED:
                    assert resumed instanceof BatchRetrieval.Interrupted
                    assert resumed.page().members().empty
                    def retained = resumed.page().checkpoint()
                    assert retained.object() == checkpoint.object()
                    assert retained.recordsRead() == checkpoint.recordsRead()
                    assert retained.verifiedPrefix() == checkpoint.verifiedPrefix()
                    break
            }
            resumed.page().used() == new RetrievalUsage(82, admittedRecords)
            fixture.peer.requests()*.path() == [RESULT_PATH, RESULT_PATH]
            fixture.authority.committedWrites().empty
        }

        cleanup:
        fixture?.close()

        where:
        prefix         || admittedRecords
        Prefix.INTACT  || 2
        Prefix.ALTERED || 1
    }

    def "the last complete line survives a byte crossing in the same buffer with #trailer"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def line = row(FIRST)
        def length = utf8(line).size()
        def reservation = reserve('exact', length, 2)
        def read = fixture.read(fixture.accepted(), [reservation: reservation])
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.protocol.outcomes['answer'] = hardRefusal()
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjsonChunks(line + extra))

        when:
        def outcome = client.retrieve(read, fixture.options())

        then:
        verifyAll {
            outcome.class == type
            outcome.page().members()*.id()*.text() == [FIRST]
            outcome.page().checkpoint().recordsRead() == 1
            outcome.page().checkpoint().object() == read.object()
            outcome.page().used() == new RetrievalUsage(length, 1)
            fixture.protocol.memberDecodes*.text() == [FIRST]
            fixture.authority.startCalls.get() == 1
            fixture.peer.requests()*.path() == [RESULT_PATH]
        }

        cleanup:
        fixture?.close()

        where:
        trailer         | extra || type
        'verified EOF'  | ''    || BatchRetrieval.Ended
        'one extra byte' | '{'  || BatchRetrieval.BudgetExhausted
    }

    def "retrieval of #offeredRecords complete records with a one-record reservation returns #expectedType.simpleName"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def records = [row(FIRST), row(SECOND)]
        int recordCap = 1
        long byteBudget = utf8(records.join()).size() + 1L
        def reservation = reserve('record-cap', byteBudget, recordCap)
        def request = fixture.read(fixture.accepted(), [reservation: reservation])
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.protocol.outcomes['answer'] = hardRefusal()
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjsonChunks(records.take(offeredRecords).join()))

        when:
        def outcome = client.retrieve(request, fixture.options())

        then:
        outcome.class == expectedType
        def page = outcome.page()
        def expectedMemberIds = [FIRST]
        def expectedPermits = [reservation.permit()]
        def expectedMethods = ['GET']
        def expectedPaths = [RESULT_PATH]
        def requests = fixture.peer.requests()
        verifyAll {
            page.used().records() == recordCap
            page.checkpoint().recordsRead() == recordCap
            page.checkpoint().object() == request.object()

            def memberIds = page.members()*.id()*.text()
            !memberIds.empty
            !expectedMemberIds.empty
            memberIds.size() == expectedMemberIds.size()
            memberIds == expectedMemberIds

            def decodedMemberIds = fixture.protocol.memberDecodes*.text()
            !decodedMemberIds.empty
            !expectedMemberIds.empty
            decodedMemberIds.size() == expectedMemberIds.size()
            decodedMemberIds == expectedMemberIds

            def permits = fixture.authority.committedReads()*.reserved()*.permit()
            !permits.empty
            !expectedPermits.empty
            permits.size() == expectedPermits.size()
            permits == expectedPermits

            def methods = requests*.method()
            !methods.empty
            !expectedMethods.empty
            methods.size() == expectedMethods.size()
            methods == expectedMethods

            def paths = requests*.path()
            !paths.empty
            !expectedPaths.empty
            paths.size() == expectedPaths.size()
            paths == expectedPaths
        }

        cleanup:
        fixture?.close()

        where:
        offeredRecords || expectedType
        1              || BatchRetrieval.Ended
        2              || BatchRetrieval.BudgetExhausted
    }

    private static BatchAttempt sentUpload(BatchTestData fixture) {
        def original = originalAttempt(fixture.uploadStage(), 'claimed-upload')
        fixture.authority.consume(original)
        original
    }

    private static void lookupPage(BatchTestData fixture, int index, List<BatchProtocol.SubmissionMatch> matches,
                                   String cursor, Runnable beforeReply = {}) {
        def pageKey = 'page-' + index
        fixture.protocol.lookups[pageKey] = {
            def page = new BatchProtocol.LookupPage(matches, Optional.ofNullable(cursor).map { utf8(it) }, fixture.bounds)
            beforeReply.run()
            page
        }
        fixture.enqueue(PeerRoute.get('/lookup/' + index), json(response(pageKey)))
    }
}
