package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.catalog.fixture.CatalogTestData.*
import static org.libprunus.ai.client.fixture.PeerReply.json
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.response
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.batch.fixture.BatchManifestBuilder
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.identity.*
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.protocol.BatchProtocol
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class BatchIdentityBindingIntegrationSpec extends Specification {
    def 'snapshot schema depth and cumulative nodes independently constrain save and restore'() {
        given:
        def bounds = org.libprunus.ai.construction.ConstructionBounds.builder().batchSchemaDepth(1).items(3).build()
        def flat = new org.libprunus.json.JsonArray([])
        def nested = new org.libprunus.json.JsonArray([flat])
        def source = new BatchSnapshotCodec.Output(512, org.libprunus.ai.construction.ConstructionBounds.PROFILE)
        [flat, flat, flat, flat, nested].each { source.schema(it) }
        def encoded = source.seal().asReadOnlyBuffer()
        def input = new BatchSnapshotCodec.Input(encoded, bounds)

        when:
        def accepted = (1..3).collect { input.schema() }
        input.schema()

        then:
        thrown(IllegalArgumentException)
        accepted == [flat, flat, flat]

        when:
        new BatchSnapshotCodec.Input(encoded, bounds).schema()

        then:
        thrown(IllegalArgumentException)

        when:
        new BatchSnapshotCodec.Output(512, bounds).schema(nested)

        then:
        thrown(IllegalArgumentException)
    }

    def "a frozen creation refuses a changed #binding before a write can be authorized"() {
        given:
        def fixture = new BatchTestData()
        def key = '17'
        def stage = fixture.creationStage(key)
        def fields = stage.fields()
        def file = stage.file()
        def manifest = fields.manifest()
        def original = fields.original()
        def supplied = switch (binding) {
            case CreationBinding.KIND -> stageVariant(original, [kind: BatchStageKind.UPLOAD])
            case CreationBinding.STAGE -> stageVariant(original, [stage: file.upload().stage()])
            case CreationBinding.MODEL -> stageVariant(original, [model: identity('kite', 'other-descriptor')])
            case CreationBinding.DESTINATION -> stageVariant(original, [destination: destination('other-account')])
            case CreationBinding.ROUTE -> stageVariant(original, [route: otherRoute()])
            case CreationBinding.DIGEST -> stageVariant(original, [digest: fixture.manifest('other').digest()])
            case CreationBinding.LOGICAL_ID, CreationBinding.DEADLINE -> original
        }
        def suppliedManifest = switch (binding) {
            case CreationBinding.DIGEST -> fixture.manifest('other')
            case CreationBinding.LOGICAL_ID -> BatchManifestBuilder.from(manifest).withId(new BatchId('other-batch'))
            case CreationBinding.DEADLINE -> fixture.manifest(key, Optional.of(NOW.plusSeconds(1)))
            default -> manifest
        }
        def originalFacts = fields.original().lookupFacts().orElseThrow()
        def suppliedFacts = switch (supplied.kind()) {
            case BatchStageKind.UPLOAD ->
                new OriginalBatchStage.UploadFacts(suppliedManifest, originalFacts.requestDigest(), originalFacts.fileDigest())
            case BatchStageKind.FILE_CREATION ->
                new OriginalBatchStage.CreationFacts(suppliedManifest, originalFacts.requestDigest(), originalFacts.upload())
        }
        def refusal = switch (binding) {
            case CreationBinding.DEADLINE ->
                [message: 'Lookup facts must match the original stage and manifest', subject: 'batch lookup facts']
            case CreationBinding.KIND, CreationBinding.STAGE, CreationBinding.MODEL, CreationBinding.DESTINATION,
                 CreationBinding.ROUTE, CreationBinding.DIGEST, CreationBinding.LOGICAL_ID ->
                [message: 'File creation stage must match the original upload', subject: 'file creation stage']
        }
        def log = new RefusalLogCapture()

        when:
        def suppliedFields = new BatchStageFields(supplied, suppliedFacts, fields.request())
        new FrozenBatchStage.FileCreation(suppliedFields, file)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == refusal.message
        log.assertRefusal(RefusalRule.BINDING.label(), refusal.subject)
        fixture.authority.committedWrites().empty
        fixture.peer.requests().empty

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        binding << CreationBinding.values()
    }

    def "an uploaded file refuses a changed #binding in its original receipt"() {
        given:
        def fixture = new BatchTestData()
        def file = fixture.file()
        def upload = file.upload()
        def changes = switch (binding) {
            case UploadBinding.KIND -> [upload: fixture.creationStage().fields().original()]
            case UploadBinding.PROOF -> [proof: fixture.file('other').submissionProof()]
            case UploadBinding.CLEANUP_STAGE -> [target: fixture.object(fixture.file('other').upload(), BatchObjectKind.INPUT, FILE)]
            case UploadBinding.CLEANUP_KIND -> [target: fixture.object(upload, BatchObjectKind.RESULT, FILE)]
            case UploadBinding.FILE_ID -> [id: new RemoteFileId('other-file')]
            case UploadBinding.MANIFEST -> [manifest: fixture.manifest('other')]
        }
        def log = new RefusalLogCapture()

        when:
        fileVariant(file, changes)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Uploaded file must match the original upload and cleanup target'
        fixture.authority.committedWrites().empty
        fixture.peer.requests().empty
        log.assertRefusal(RefusalRule.BINDING.label(), 'uploaded file')

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        binding << UploadBinding.values()
    }

    def "a batch #boundary rejects an original value from the wrong stage"() {
        given:
        def fixture = new BatchTestData()
        def upload = fixture.uploadStage()
        def creation = fixture.creationStage()
        def accepted = fixture.accepted()
        def log = new RefusalLogCapture()

        when:
        switch (boundary) {
            case Boundary.UPLOAD -> new FrozenBatchStage.Upload(creation.fields())
            case Boundary.CONSUME -> new BatchAttempt(creation.fields().original(), new ExchangeId('create-exchange'),
                creation.fields().requestDigest(), new BatchId('other-batch'), Optional.of(creation.file()))
            case Boundary.ACCEPTANCE_KEY -> new BatchAcceptance(upload.fields().original(), accepted.id(), RESULT_WINDOW)
            case Boundary.ACCEPTANCE_STAGE -> acceptanceVariant(accepted, [creation: upload.fields().original()])
            case Boundary.ACCEPTANCE_MANIFEST -> acceptanceVariant(accepted, [manifest: fixture.manifest('other')])
            case Boundary.PROOF_STAGE -> new UploadSubmissionProof(creation.fields().original(),
                new ExchangeId('create-exchange'), utf8('proof'))
            case Boundary.PROOF_EVIDENCE -> new UploadSubmissionProof(upload.fields().original(),
                new ExchangeId('upload-exchange'), utf8(''))
        }

        then:
        thrown(IllegalArgumentException)
        fixture.authority.committedWrites().empty
        fixture.peer.requests().empty
        log.assertRefusal(rule.label(), subject)

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        boundary                     || rule                | subject
        Boundary.UPLOAD              || RefusalRule.BINDING | 'upload stage'
        Boundary.CONSUME             || RefusalRule.BINDING | 'batch id'
        Boundary.ACCEPTANCE_KEY      || RefusalRule.BINDING | 'original creation stage'
        Boundary.ACCEPTANCE_STAGE    || RefusalRule.BINDING | 'accepted batch'
        Boundary.ACCEPTANCE_MANIFEST || RefusalRule.BINDING | 'accepted batch'
        Boundary.PROOF_STAGE         || RefusalRule.BINDING | 'upload submission proof'
        Boundary.PROOF_EVIDENCE      || RefusalRule.NONEMPTY | 'upload submission evidence'
    }

    def "original stage identity differs when only #field changes"() {
        given:
        def fixture = new BatchTestData()
        def original = fixture.uploadStage().fields().original()
        def variant = switch (field) {
            case StageField.TYPE -> original.stage()
            case StageField.STAGE -> stageVariant(original, [stage: new BatchStageId('other-stage')])
            case StageField.MODEL -> stageVariant(original, [model: identity('kite', 'other-descriptor')])
            case StageField.DESTINATION -> stageVariant(original, [destination: destination('other-account')])
            case StageField.ROUTE -> stageVariant(original, [route: otherRoute()])
            case StageField.DIGEST -> stageVariant(original, [digest: fixture.manifest('other').digest()])
            case StageField.KIND -> stageVariant(original, [kind: BatchStageKind.FILE_CREATION])
        }

        when:
        def sameOriginal = original.equals(variant)

        then:
        !sameOriginal

        cleanup:
        fixture?.close()

        where:
        field << StageField.values()
    }

    def "object identity differs when only #field changes"() {
        given:
        def fixture = new BatchTestData()
        def original = fixture.accepted().creation()
        def result = fixture.object(original, BatchObjectKind.RESULT, RESULT)
        def variant = switch (field) {
            case ObjectField.TYPE -> result.original()
            case ObjectField.STAGE -> fixture.object(fixture.accepted('other').creation(), BatchObjectKind.RESULT, RESULT)
            case ObjectField.KIND -> fixture.object(original, BatchObjectKind.ERROR, RESULT)
            case ObjectField.ID -> fixture.object(original, BatchObjectKind.RESULT, ERROR)
        }

        when:
        def sameObject = result.equals(variant)

        then:
        !sameObject

        cleanup:
        fixture?.close()

        where:
        field << ObjectField.values()
    }

    def 'an accepted batch identifier beginning with a signature character restores unchanged'() {
        given:
        def fixture = new BatchTestData()
        def creation = fixture.creationStage().fields()
        def id = new RemoteBatchId('\uFEFFcontainer-17')
        def acceptance = new BatchAcceptance(creation.original(), id, RESULT_WINDOW)
        def timing = fixture.authority.recordAccepted(acceptance).timing()
        def accepted = new AcceptedBatch(id, creation.original(), creation.manifest(), timing)
        def original = fixture.open().batch()
        def snapshot = original.saveAccepted(accepted)
        def restoring = fixture.open().batch()

        when:
        def outcome = restoring.restore(snapshot, { bytes, purpose ->
            bytes == snapshot && purpose == BatchRecoveryPurpose.ACCEPTED_BATCH
        })

        then:
        outcome instanceof BatchRestoration.Accepted
        outcome.batch().id() == id
        fixture.authority.acceptanceCalls.get() == 1
        fixture.peer.requests().empty

        cleanup:
        fixture?.close()
    }

    def 'an accepted upload retains the original frozen JSONL digest in its receipt'() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def stage = client.prepare(fixture.preparation()).stage()
        def frozenDigest = stage.fields().original().lookupFacts().orElseThrow().fileDigest()
        def confirmedDigest = Bytes.copyOf(frozenDigest.toArray())
        fixture.protocol.writes['accepted'] = { operation, head ->
            def original = fixture.match(fixture.authority.committedWrites().first())
            def file = original.object()
            def confirmed = new BatchProtocol.AcceptedObject.File(file.id(), confirmedDigest, file.cleanupTarget(), file.evidence())
            new BatchProtocol.WriteResponse.Accepted(new BatchProtocol.SubmissionMatch(original.original(), confirmed))
        }
        fixture.enqueue(PeerRoute.post('/upload'), json(response('accepted')))

        when:
        def result = client.upload(stage, fixture.options())

        then:
        result.outcome() instanceof BatchSubmission.Accepted
        result.outcome().object().file().fileDigest().is(frozenDigest)
        frozenDigest == BatchFileBody.digest(FILE_BYTES)
        !frozenDigest.is(confirmedDigest)

        cleanup:
        fixture?.close()
    }

    private static OperationRoute otherRoute() {
        new OperationRoute(Operation.GENERATE, Delivery.BATCH, new ProcessingId('other-batch-route'))
    }

    private enum CreationBinding {
        KIND, STAGE, MODEL, DESTINATION, ROUTE, DIGEST, LOGICAL_ID, DEADLINE
    }

    private enum UploadBinding {
        KIND, PROOF, CLEANUP_STAGE, CLEANUP_KIND, FILE_ID, MANIFEST
    }

    private enum Boundary {
        UPLOAD, CONSUME, ACCEPTANCE_KEY, ACCEPTANCE_STAGE, ACCEPTANCE_MANIFEST, PROOF_STAGE, PROOF_EVIDENCE
    }

    private enum StageField {
        TYPE, STAGE, MODEL, DESTINATION, ROUTE, DIGEST, KIND
    }

    private enum ObjectField {
        TYPE, STAGE, KIND, ID
    }
}
