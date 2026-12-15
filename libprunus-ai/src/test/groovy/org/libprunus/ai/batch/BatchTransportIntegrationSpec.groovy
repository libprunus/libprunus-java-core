package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.client.fixture.PeerReply.drop
import static org.libprunus.ai.client.fixture.PeerReply.json
import static org.libprunus.ai.credential.fixture.FixtureWorkers.result
import static org.libprunus.ai.credential.fixture.PublicationTestBarrier.awaitSignal
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.response
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.ModelPeer
import org.libprunus.ai.client.fixture.PeerBody
import org.libprunus.ai.client.fixture.PeerMethod
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.client.fixture.PeerScript
import org.libprunus.ai.clock.CancellationSource
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.credential.fixture.FixtureWorkers
import org.libprunus.ai.identity.RemoteFileId
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.protocol.BatchProtocol
import org.libprunus.core.credential.CredentialSource
import spock.lang.Specification

class BatchTransportIntegrationSpec extends Specification {
    private enum Entry {
        UPLOAD(PeerMethod.POST, '/upload', BatchSubmission.Redirected),
        CREATE_FILE(PeerMethod.POST, '/create', BatchSubmission.Redirected),
        LOOKUP(PeerMethod.GET, '/lookup/1', BatchLookup.Redirected),
        STATUS(PeerMethod.GET, STATUS_PATH, BatchStatus.Redirected),
        RETRIEVE(PeerMethod.GET, RESULT_PATH, BatchRetrieval.Redirected)

        final PeerMethod method
        final String path
        final Class redirected

        Entry(PeerMethod method, String path, Class redirected) {
            this.method = method
            this.path = path
            this.redirected = redirected
        }
    }

    def "a reused status GET is received once after the peer drops confirmation"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open()
        def accepted = fixture.accepted()
        fixture.protocol.statuses['pending'] = new BatchProtocol.StatusResponse.Pending(accepted.id(), new RemoteFileId(FILE))
        fixture.enqueue(PeerRoute.get(STATUS_PATH), PeerReply.keepingConnection(200, ['Content-Type': ['application/json']],
            new PeerBody.Sized(utf8(response('pending')))))
        fixture.enqueue(PeerRoute.get(STATUS_PATH), drop())

        when:
        def warm = client.batch().status(accepted, fixture.options())
        awaitIdleConnection(client)
        def dropped = client.batch().status(accepted, fixture.options())

        then:
        verifyAll {
            warm == new BatchStatus.Pending()
            dropped == new BatchStatus.Unavailable()
            fixture.peer.requests()*.method() == ['GET', 'GET']
            fixture.peer.requests()*.path() == [STATUS_PATH, STATUS_PATH]
            fixture.peer.requests()*.connection().toSet().size() == 1
            fixture.authority.committedWrites().empty
        }
        def returned = client.capacity().tryReserve().orElseThrow()
        client.capacity().tryReserve().isEmpty()

        cleanup:
        returned?.close()
        fixture?.close()
    }

    def "a bounded batch redirect preserves the original response and sends zero next-hop requests for #entry"() {
        given:
        def fixture = new BatchTestData()
        def nextHop = ModelPeer.onLoopback(new PeerScript())
        def client = fixture.open().batch()
        def stage = fixture.uploadStage()
        def fields = stage.fields()
        def accepted = fixture.accepted()
        def read = fixture.read(accepted)
        def path = entry.path
        def original = fields.original()
        if (entry == Entry.LOOKUP) {
            fixture.authority.consume(originalAttempt(stage, 'sent-original'))
        }
        String location = nextHop.origin().resolve('/unexpected').toString()
        fixture.enqueue(new PeerRoute(entry.method, path), PeerReply.sized(307,
            ['Content-Type': ['application/json'], 'Location': [location], 'X-Evidence': ['first', 'second']], utf8('{"redirect-body":"original"}')))

        when:
        def outcome = switch (entry) {
            case Entry.UPLOAD -> client.upload(stage, fixture.options()).outcome()
            case Entry.CREATE_FILE -> client.createFile(fixture.creationStage(), fixture.options()).outcome()
            case Entry.LOOKUP -> client.lookup(original, fixture.options())
            case Entry.STATUS -> client.status(accepted, fixture.options())
            case Entry.RETRIEVE -> client.retrieve(read, fixture.options())
        }

        then:
        outcome.class == redirected
        def redirect = outcome.response()
        verifyAll {
            redirect.status() == 307
            redirect.headers().findAll { it.name().equalsIgnoreCase('x-evidence') }*.value() == ['first', 'second']
            redirect.headers().findAll { it.name().equalsIgnoreCase('location') }*.value() == [location]
            redirect.body() == utf8('{"redirect-body":"original"}')
            fixture.peer.requests()*.path() == [path]
            nextHop.requests().empty
        }

        cleanup:
        try {
            fixture?.close()
        } finally {
            nextHop?.close()
        }

        where:
        entry << Entry.values()
        redirected = entry.redirected
    }

    def "in-window cancellation before submission stops the upload without consuming the attempt"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open()
        def source = CancellationSource.create()
        def options = fixture.options(source.signal())
        source.cancel()

        when:
        def outcome = client.batch().upload(fixture.uploadStage(), options)

        then:
        verifyAll {
            outcome.outcome() == new BatchSubmission.StoppedBeforeHandoff(HandoffStopReason.CANCELLED)
            outcome.handoff() == new HandoffEvidence.Unproven()
            fixture.authority.consumeCalls.get() == 0
            fixture.peer.requests().empty
        }
        def returned = client.capacity().tryReserve().orElseThrow()
        client.capacity().tryReserve().isEmpty()

        cleanup:
        returned?.close()
        fixture?.close()
    }

    def "in-flight cancellation closes the original upload and leaves a separate exchange live"() {
        given:
        def fixture = new BatchTestData()
        def workers = new FixtureWorkers()
        def original = fixture.open()
        def unrelated = fixture.open()
        def source = CancellationSource.create()
        def entered = new CompletableFuture<Void>()
        def release = workers.releaseOnClose()
        fixture.enqueue(PeerRoute.post('/upload'), drop())
        fixture.beforeReply(PeerRoute.post('/upload')) {
            fixture.proveFirstWrite(fixture.authority.committedWrites().first())
            entered.complete(null)
            awaitSignal(release, 'finish held original response')
        }
        def accepted = fixture.accepted()
        fixture.protocol.statuses['pending'] = new BatchProtocol.StatusResponse.Pending(accepted.id(), new RemoteFileId(FILE))
        fixture.enqueue(PeerRoute.get(STATUS_PATH), json(response('pending')))

        when:
        def uploading = workers.start('original upload', {
            try {
                original.batch().upload(fixture.uploadStage(), fixture.options(source.signal()))
            } catch (Throwable failure) {
                entered.completeExceptionally(failure)
                throw failure
            }
        } as Callable)
        result(entered)
        source.cancel()
        def stopped = result(uploading)
        def control = unrelated.batch().status(accepted, fixture.options())

        then:
        verifyAll {
            stopped.outcome() instanceof BatchSubmission.Uncertain
            stopped.handoff() instanceof HandoffEvidence.Proven
            stopped.handoff().exchange() == fixture.authority.committedWrites()[0].exchange()
            control == new BatchStatus.Pending()
            fixture.peer.requests()*.path() == ['/upload', STATUS_PATH]
            fixture.authority.committedWrites().size() == 1
        }
        def returned = original.capacity().tryReserve().orElseThrow()
        original.capacity().tryReserve().isEmpty()

        cleanup:
        release?.countDown()
        returned?.close()
        try {
            workers?.close()
        } finally {
            fixture?.close()
        }
    }

    def "at the original earliest start cutoff the upload proves zero execute"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def stage = fixture.uploadStage('17', Optional.of(NOW.plusSeconds(2)))
        def options = fixture.options()
        fixture.clock.advance(Duration.ofSeconds(2))

        when:
        def outcome = client.upload(stage, options)

        then:
        verifyAll {
            outcome.outcome() == new BatchSubmission.NotStarted()
            outcome.handoff() == new HandoffEvidence.Unproven()
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "a completed batch exchange releases its bounded cancellation registration"() {
        given:
        def bounds = ConstructionBounds.builder().cancellationRegistrations(1).build()
        def fixture = new BatchTestData(bounds: bounds)
        def client = fixture.open()
        def accepted = fixture.accepted()
        def source = CancellationSource.create(bounds)
        int laterCalls = 0
        fixture.protocol.statuses['pending'] = new BatchProtocol.StatusResponse.Pending(accepted.id(), new RemoteFileId(FILE))
        fixture.enqueue(PeerRoute.get(STATUS_PATH), json(response('pending')))

        when:
        def status = client.batch().status(accepted, fixture.options(source.signal()))
        def later = source.signal().onCancel { laterCalls++ }
        source.cancel()

        then:
        verifyAll {
            status == new BatchStatus.Pending()
            laterCalls == 1
            fixture.peer.requests()*.path() == [STATUS_PATH]
            fixture.authority.committedWrites().empty
        }

        cleanup:
        later?.close()
        fixture?.close()
    }

    def "unavailable credentials leave the upload stage unconsumed for a successful retry"() {
        given:
        def firstLoan = true
        def source = { request, consumer ->
            if (firstLoan) {
                firstLoan = false
                return CredentialSource.CredentialUseResult.UNAVAILABLE
            }
            CredentialSource.lend('fixture-material'.toCharArray(), consumer)
        } as CredentialSource
        def fixture = new BatchTestData(credentials: source)
        def client = fixture.open().batch()
        def stage = fixture.uploadStage()
        fixture.acceptWrite('/upload')

        when:
        def refused = client.upload(stage, fixture.options())
        def accepted = client.upload(stage, fixture.options())

        then:
        verifyAll {
            refused.outcome() == new BatchSubmission.StoppedBeforeHandoff(HandoffStopReason.CREDENTIALS)
            refused.handoff() == new HandoffEvidence.Unproven()
            accepted.outcome() instanceof BatchSubmission.Accepted
            fixture.authority.consumeCalls.get() == 1
            fixture.authority.committedWrites()*.original() == [stage.fields().original()]
            fixture.peer.requests()*.path() == ['/upload']
        }

        cleanup:
        fixture?.close()
    }
}
