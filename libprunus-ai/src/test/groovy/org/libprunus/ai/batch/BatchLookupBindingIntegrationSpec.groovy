package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.client.fixture.PeerReply.drop
import static org.libprunus.ai.client.fixture.PeerReply.json
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.response
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.batch.fixture.BatchManifestBuilder
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.clock.CancellationSource
import org.libprunus.ai.identity.*
import org.libprunus.ai.protocol.BatchProtocol
import spock.lang.Specification

class BatchLookupBindingIntegrationSpec extends Specification {
    private static final String LOOKUP_PATH = '/lookup/1'

    def "lookup rejects an original authority response with #defect before a remote read"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def stage = creationStage(client, fixture)
        def attempt = originalAttempt(stage)
        def original = stage.original()
        def facts = original.lookupFacts().orElseThrow()
        def upload = facts.upload()
        def other = originalAttempt(fixture.creationStage('other'))
        def mismatch = digest(utf8('different frozen bytes'))
        def (supplied, reading) = switch (defect) {
            case AuthorityDefect.UNAVAILABLE -> [original, new BatchAttemptAuthority.Reading.Unavailable()]
            case AuthorityDefect.FOREIGN_SENT -> [original, new BatchAttemptAuthority.Reading.Sent(other)]
            case AuthorityDefect.FOREIGN_PROOF -> [original, new BatchAttemptAuthority.Reading.NotHandedOff(Optional.of(other))]
            case AuthorityDefect.REQUEST_DIGEST -> [
                original.forLookup(new OriginalBatchStage.CreationFacts(facts.manifest(), mismatch, upload)), new BatchAttemptAuthority.Reading.Sent(attempt)]
            case AuthorityDefect.BATCH_ID -> {
                def manifest = BatchManifestBuilder.forLookup(facts.manifest(), original.route())
                    .withId(new BatchId('other-batch'))
                yield [original.forLookup(new OriginalBatchStage.CreationFacts(manifest, facts.requestDigest(), upload)), new BatchAttemptAuthority.Reading.Sent(attempt)]
            }
            case AuthorityDefect.UPLOAD_STAGE -> [withUpload(original,
                new OriginalBatchStage.UploadBinding(new BatchStageId('other-upload'), upload.file(), upload.digest())),
                new BatchAttemptAuthority.Reading.Sent(attempt)]
            case AuthorityDefect.UPLOAD_FILE -> [withUpload(original,
                new OriginalBatchStage.UploadBinding(upload.stage(), new RemoteFileId('other-file'), upload.digest())),
                new BatchAttemptAuthority.Reading.Sent(attempt)]
            case AuthorityDefect.UPLOAD_DIGEST -> [withUpload(original,
                new OriginalBatchStage.UploadBinding(upload.stage(), upload.file(), mismatch)),
                new BatchAttemptAuthority.Reading.Sent(attempt)]
        }
        def inspected = []
        fixture.authority.readAttempt = { requested ->
            inspected.add(requested)
            reading
        }

        when:
        def result = client.lookup(supplied, fixture.options())

        then:
        verifyAll {
            result == new BatchLookup.Uncertain()
            inspected.size() == 1
            inspected.first().is(supplied)
            fixture.protocol.lookupRequests.empty
            fixture.peer.requests().empty
            fixture.authority.committedWrites().empty
        }

        cleanup:
        fixture?.close()

        where:
        defect << AuthorityDefect.values()
    }

    def "a durable nonhandoff proof for the original attempt closes lookup without a remote read"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def frozen = fixture.uploadStage()
        def attempt = originalAttempt(frozen)
        def original = frozen.original()
        fixture.authority.readAttempt = { new BatchAttemptAuthority.Reading.NotHandedOff(Optional.of(attempt)) }

        when:
        def result = client.lookup(original, fixture.options())

        then:
        verifyAll {
            result == new BatchLookup.NotHandedOff()
            fixture.protocol.lookupRequests.empty
            fixture.peer.requests().empty
            fixture.authority.committedWrites().empty
        }

        cleanup:
        fixture?.close()
    }

    def "lookup refuses the remote #defect and never consumes a replacement attempt"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def prepared = client.prepare(fixture.preparation())
        assert prepared instanceof BatchPreparing.Prepared
        def stage = prepared.stage()
        def attempt = originalAttempt(stage)
        assert fixture.authority.consume(attempt) == BatchAttemptClaim.CONSUMED
        def match = fixture.match(attempt)
        def original = match.original()
        def file = match.object()
        def candidate = switch (defect) {
            case CandidateDefect.STAGE -> new BatchProtocol.SubmissionMatch(
                new BatchProtocol.SubmissionIdentity(new BatchStageId('other-stage'), original.exchange(),
                    original.origin(), original.manifestDigest()), file)
            case CandidateDefect.ROUTE -> new BatchProtocol.SubmissionMatch(
                new BatchProtocol.SubmissionIdentity(original.stage(), original.exchange(),
                    new BatchProtocol.Origin(original.origin().destination(), SINGLE), original.manifestDigest()), file)
            case CandidateDefect.MANIFEST_DIGEST -> new BatchProtocol.SubmissionMatch(
                new BatchProtocol.SubmissionIdentity(original.stage(), original.exchange(), original.origin(),
                    digest(utf8('other-manifest'))), file)
            case CandidateDefect.FILE_DIGEST -> new BatchProtocol.SubmissionMatch(original,
                new BatchProtocol.AcceptedObject.File(file.id(), digest(utf8('other-file-data')), file.cleanupTarget(), file.evidence()))
            case CandidateDefect.CLEANUP_ID -> new BatchProtocol.SubmissionMatch(original,
                new BatchProtocol.AcceptedObject.File(file.id(), file.fileDigest(), fixture.exact('other-file'), file.evidence()))
            case CandidateDefect.EMPTY_PROOF -> new BatchProtocol.SubmissionMatch(original,
                new BatchProtocol.AcceptedObject.File(file.id(), file.fileDigest(), file.cleanupTarget(), utf8('')))
            case CandidateDefect.CONTAINER_FOR_UPLOAD -> new BatchProtocol.SubmissionMatch(original,
                new BatchProtocol.AcceptedObject.Container(new RemoteBatchId(REMOTE_BATCH), file.id()))
        }
        fixture.protocol.lookups['candidate'] = {
            new BatchProtocol.LookupPage([candidate], Optional.empty(), fixture.bounds)
        }
        fixture.enqueue(PeerRoute.get(LOOKUP_PATH), json(response('candidate')))

        when:
        def result = client.lookup(stage.original(), fixture.options())

        then:
        verifyAll {
            result == new BatchLookup.Uncertain()
            fixture.peer.requests().size() == 1
            fixture.peer.requests().first().path() == LOOKUP_PATH
            fixture.authority.consumeCalls.get() == 1
            fixture.authority.committedWrites().size() == 1
            fixture.authority.committedWrites().first().is(attempt)
            fixture.authority.acceptanceCalls.get() == 0
        }

        cleanup:
        fixture?.close()

        where:
        defect << CandidateDefect.values()
    }

    def "creation lookup refuses #defect without recording acceptance"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def stage = creationStage(client, fixture)
        def attempt = originalAttempt(stage)
        assert fixture.authority.consume(attempt) == BatchAttemptClaim.CONSUMED
        def match = fixture.match(attempt)
        def wrong = switch (defect) {
            case CreationDefect.WRONG_INPUT -> new BatchProtocol.AcceptedObject.Container(match.object().id(),
                new RemoteFileId('other-file'))
            case CreationDefect.FILE_FOR_CONTAINER -> fixture.match(originalAttempt(fixture.uploadStage())).object()
        }
        fixture.protocol.lookups['candidate'] = {
            new BatchProtocol.LookupPage([new BatchProtocol.SubmissionMatch(match.original(), wrong)], Optional.empty(), fixture.bounds)
        }
        fixture.enqueue(PeerRoute.get(LOOKUP_PATH), json(response('candidate')))

        when:
        def result = client.lookup(stage.original(), fixture.options())

        then:
        verifyAll {
            result == new BatchLookup.Uncertain()
            fixture.authority.acceptanceCalls.get() == 0
            fixture.authority.consumeCalls.get() == 1
            fixture.peer.requests().size() == 1
            fixture.peer.requests().first().path() == LOOKUP_PATH
        }

        cleanup:
        fixture?.close()

        where:
        defect << CreationDefect.values()
    }

    def "lookup leaves the original attempt unresolved on #interruption"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def frozen = fixture.uploadStage()
        def original = frozen.original()
        def attempt = originalAttempt(frozen)
        assert fixture.authority.consume(attempt) == BatchAttemptClaim.CONSUMED
        def cancellation = CancellationSource.create()
        def requestCount = switch (interruption) {
            case Interruption.CANCELLED -> {
                cancellation.cancel()
                yield 0
            }
            case Interruption.DROPPED -> {
                fixture.enqueue(PeerRoute.get(LOOKUP_PATH), drop())
                yield 1
            }
            case Interruption.REPEATED_CURSOR -> {
                fixture.protocol.lookups['repeating-page'] = {
                    new BatchProtocol.LookupPage([], Optional.of(utf8('2')), fixture.bounds)
                }
                fixture.enqueue(PeerRoute.get(LOOKUP_PATH), json(response('repeating-page')))
                fixture.enqueue(PeerRoute.get('/lookup/2'), json(response('repeating-page')))
                yield 2
            }
        }

        when:
        def result = client.lookup(original, fixture.options(cancellation.signal()))

        then:
        verifyAll {
            result == new BatchLookup.Uncertain()
            fixture.peer.requests().size() == requestCount
            fixture.peer.requests().every { it.path().startsWith('/lookup/') }
            fixture.authority.consumeCalls.get() == 1
            fixture.authority.committedWrites().size() == 1
            fixture.authority.committedWrites().first().is(attempt)
        }

        cleanup:
        fixture?.close()

        where:
        interruption << Interruption.values()
    }

    private static FrozenBatchStage.FileCreation creationStage(BatchClient client, BatchTestData fixture) {
        def request = client.fileCreation(fixture.file(), new FileCreationStage(new BatchStageId('create-17'), Optional.empty()))
        def prepared = client.prepareCreation(request)
        assert prepared instanceof BatchPreparing.Prepared
        (FrozenBatchStage.FileCreation) prepared.stage()
    }

    private static OriginalBatchStage withUpload(OriginalBatchStage original, OriginalBatchStage.UploadBinding binding) {
        def facts = original.lookupFacts().orElseThrow()
        original.forLookup(new OriginalBatchStage.CreationFacts(facts.manifest(), facts.requestDigest(), binding))
    }

    private enum AuthorityDefect {
        UNAVAILABLE, FOREIGN_SENT, FOREIGN_PROOF, REQUEST_DIGEST, BATCH_ID, UPLOAD_STAGE, UPLOAD_FILE, UPLOAD_DIGEST
    }

    private enum CandidateDefect {
        STAGE, ROUTE, MANIFEST_DIGEST, FILE_DIGEST, CLEANUP_ID, EMPTY_PROOF, CONTAINER_FOR_UPLOAD
    }

    private enum CreationDefect {
        WRONG_INPUT, FILE_FOR_CONTAINER
    }

    private enum Interruption {
        CANCELLED, DROPPED, REPEATED_CURSOR
    }
}
