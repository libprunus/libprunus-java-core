package org.libprunus.ai.openai.batches

import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.BATCH_ROUTE
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.generation

import org.libprunus.ai.batch.AcceptedBatch
import org.libprunus.ai.batch.BatchAcceptedObject
import org.libprunus.ai.batch.BatchInput
import org.libprunus.ai.batch.BatchPreparation
import org.libprunus.ai.batch.BatchPreparing
import org.libprunus.ai.batch.BatchSubmission
import org.libprunus.ai.batch.BatchWriteResult
import org.libprunus.ai.batch.FileCreationStage
import org.libprunus.ai.batch.UploadedFile
import org.libprunus.ai.client.fixture.PeerBody
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.identity.BatchId
import org.libprunus.ai.identity.BatchStageId
import org.libprunus.ai.identity.CustomId
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.openai.batches.fixture.FilesAndBatchesReplies
import org.libprunus.ai.openai.registration.fixture.FileBatchHarness
import org.libprunus.ai.request.CacheIntent
import org.libprunus.ai.request.CallRequest
import org.libprunus.ai.request.RouteSelection
import org.libprunus.core.bytes.Bytes

/** Drives the public batch client through the writes the OpenAI Files protocol serves. */
final class FileBatchClientFlow {
    private FileBatchClientFlow() {}

    static PeerReply batchObject(FilesAndBatchesReplies.BatchProgress progress, String inputFileId = 'file-leaf') {
        FilesAndBatchesReplies.batch().id('batch-leaf').inputFileId(inputFileId).progress(progress).build()
    }

    static Bytes bodyOf(PeerReply reply) {
        ((reply as PeerReply.Respond).body() as PeerBody.Sized).content()
    }

    static BatchInput member(FileBatchHarness harness, String id = 'leaf') {
        def route = RouteSelection.builder().model(harness.model().identity()).delivery(Delivery.BATCH)
            .processing(BATCH_ROUTE.processing()).build()
        new BatchInput(new CustomId(id), CallRequest.builder().route(route).cache(CacheIntent.DISABLED)
            .input(generation()).build())
    }

    static BatchPreparing.Prepared prepareUpload(FileBatchHarness harness, List<BatchInput> members = null) {
        def preparation = BatchPreparation.builder().id(new BatchId('batch')).stage(new BatchStageId('upload'))
            .members(members ?: [member(harness)]).build()
        harness.client().prepare(preparation) as BatchPreparing.Prepared
    }

    static BatchWriteResult upload(FileBatchHarness harness, PeerReply reply = FilesAndBatchesReplies.fileObject('file-leaf')) {
        harness.script().on(PeerRoute.post('/v1/files'), reply)
        harness.client().upload(prepareUpload(harness).stage(), harness.options())
    }

    static UploadedFile uploaded(FileBatchHarness harness) {
        def accepted = upload(harness).outcome() as BatchSubmission.Accepted
        (accepted.object() as BatchAcceptedObject.File).file()
    }

    static BatchWriteResult create(FileBatchHarness harness, UploadedFile file, PeerReply reply = batchObject(new FilesAndBatchesReplies.BatchProgress.Validating())) {
        harness.script().on(PeerRoute.post('/v1/batches'), reply)
        def creation = harness.client().fileCreation(file, new FileCreationStage(new BatchStageId('create'), Optional.empty()))
        def prepared = harness.client().prepareCreation(creation) as BatchPreparing.Prepared
        harness.client().createFile(prepared.stage(), harness.options())
    }

    static AcceptedBatch accepted(FileBatchHarness harness) {
        def result = create(harness, uploaded(harness)).outcome() as BatchSubmission.Accepted
        (result.object() as BatchAcceptedObject.Container).batch()
    }
}
