package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.client.fixture.PeerReply.drop
import static org.libprunus.ai.client.fixture.PeerReply.json
import static org.libprunus.ai.client.fixture.PeerReply.ndjson
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.response
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.text

import java.time.Duration
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.identity.BatchStageId
import org.libprunus.ai.protocol.BatchProtocol
import spock.lang.Specification

class BatchRecoveryIntegrationSpec extends Specification {
    def "a fresh client recovers only the unique original upload after lost confirmation"() {
        given:
        def fixture = new BatchTestData()
        def first = fixture.open()
        def upload = fixture.uploadStage()
        fixture.enqueue(PeerRoute.post('/upload'), drop())
        fixture.protocol.lookups['found'] = {
            def committed = fixture.authority.committedWrites().first()
            new BatchProtocol.LookupPage([fixture.match(committed)], Optional.empty(), fixture.bounds)
        }
        fixture.enqueue(PeerRoute.get('/lookup/1'), json(response('found')))

        when:
        def lookupEnvelope = first.batch().saveLookup(upload)
        def uncertain = first.batch().upload(upload, fixture.options())
        closeSender(first)
        def second = fixture.open().batch()
        def restored = second.restore(lookupEnvelope, { bytes, purpose ->
            bytes == lookupEnvelope && purpose == BatchRecoveryPurpose.LOOKUP
        })
        def recovered = second.lookup(restored.stage(), fixture.options())

        then:
        verifyAll {
            uncertain.outcome() instanceof BatchSubmission.Uncertain
            recovered instanceof BatchLookup.Found
            recovered.object().file().id().text() == FILE
            recovered.object().file().submissionProof().stage() == upload.original()
            recovered.object().file().submissionProof().exchange() == fixture.authority.committedWrites()[0].exchange()
            recovered.object().file().cleanupTarget() == fixture.object(upload.original(), BatchObjectKind.INPUT, FILE)
            fixture.authority.committedWrites().size() == 1
            fixture.peer.requests()*.path() == ['/upload', '/lookup/1']
            fixture.peer.requests()[0].bodyText() == UPLOAD_BODY
        }

        cleanup:
        fixture?.close()
    }

    def "creating from the recovered original file preserves its pinned member facts"() {
        given:
        def fixture = new BatchTestData()
        def old = fixture.open()
        def deadline = NOW.plusSeconds(7)
        def file = fixture.file('17', Optional.of(deadline))

        when:
        def snapshot = old.batch().saveUpload(file)
        closeSender(old)
        def fresh = fixture.open().batch()
        def restored = fresh.restore(snapshot, { bytes, purpose -> bytes == snapshot && purpose == BatchRecoveryPurpose.UPLOADED_FILE })
        def stage = new FileCreationStage(new BatchStageId('create-original'), Optional.of(deadline))
        def result = fresh.prepareCreation(fresh.fileCreation(restored.file(), stage))

        then:
        verifyAll {
            restored instanceof BatchRestoration.Upload
            restored.file().cleanupTarget() == file.cleanupTarget()
            restored.file().submissionProof().exchange() == file.submissionProof().exchange()
            result instanceof BatchPreparing.Prepared
            result.stage().manifest().members()*.id()*.text() == [FIRST, SECOND]
            result.stage().manifest().earliestMemberStart() == Optional.of(deadline)
            result.stage().original().stage() == stage.id()
            text(result.stage().fields().request().body()) == '{"file":"file-17"}'
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "a fresh client restores acceptance before its first reservation"() {
        given:
        def fixture = new BatchTestData()
        def original = fixture.open()
        def accepted = fixture.accepted()

        when:
        def snapshot = original.batch().saveAccepted(accepted)
        closeSender(original)
        fixture.clock.advance(Duration.ofMinutes(2))
        def fresh = fixture.open().batch()
        def outcome = fresh.restore(snapshot, { bytes, purpose ->
            bytes == snapshot && purpose == BatchRecoveryPurpose.ACCEPTED_BATCH
        })

        then:
        verifyAll {
            outcome instanceof BatchRestoration.Accepted
            outcome.batch().creation() == accepted.creation()
            outcome.batch().id() == accepted.id()
            outcome.batch().timing().acceptedAt() == NOW
            outcome.batch().timing().resultDeadline() == NOW.plus(RESULT_WINDOW)
            fixture.authority.acceptanceCalls.get() == 1
            fixture.authority.startCalls.get() == 0
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "after restore a read starts only for an unchanged object generation (#generation)"() {
        given:
        def fixture = new BatchTestData()
        def first = fixture.open()
        def request = fixture.read(fixture.accepted())
        fixture.authority.boundRead = request
        fixture.protocol.resultIdentity = fixture.exact()
        fixture.enqueue(PeerRoute.get(RESULT_PATH), ndjson(''))

        when:
        def snapshot = first.batch().saveRead(request)
        closeSender(first)
        def fresh = fixture.open().batch()
        def restored = fresh.restore(snapshot, { bytes, purpose -> bytes == snapshot && purpose == BatchRecoveryPurpose.RETRIEVAL })
        def chosen = fixture.object(request.batch().creation(), BatchObjectKind.RESULT, RESULT, generation)
        def resumed = fixture.read(restored.request().batch(), [object: chosen, reservation: restored.request().reserved()])
        def result = fresh.retrieve(resumed, fixture.options())

        then:
        verifyAll {
            restored instanceof BatchRestoration.Read
            restored.request().object() == request.object()
            restored.request().checkpoint().verifiedPrefix() == request.checkpoint().verifiedPrefix()
            restored.request().reserved().fence() == request.reserved().fence()
            restored.request().resultDeadline() == request.resultDeadline()
            if (generation == VERSION) {
                assert result instanceof BatchRetrieval.Ended
                assert result.page().members().empty
                assert result.page().checkpoint().object() == request.object()
                assert fixture.peer.requests()*.path() == [RESULT_PATH]
            } else {
                assert result == new BatchRetrieval.Unavailable()
                assert fixture.peer.requests().empty
                assert fixture.authority.committedReads().empty
            }
            fixture.authority.committedWrites().empty
        }

        cleanup:
        fixture?.close()

        where:
        generation << [VERSION, 'generation-later']
    }
}
