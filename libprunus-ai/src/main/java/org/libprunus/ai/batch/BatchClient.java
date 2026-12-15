package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.core.bytes.Bytes;

public final class BatchClient {

    private final BatchFreezer freezer;
    private final BatchExchange exchange;
    private final BatchReader reader;
    private final BatchSnapshot snapshots;
    private final BatchDisposal disposal;

    private BatchClient(BatchAssembly assembly) {
        require(assembly, "batch assembly", DEFAULT);
        freezer = new BatchFreezer(assembly);
        exchange = new BatchExchange(assembly);
        reader = new BatchReader(assembly);
        disposal = new BatchDisposal(assembly);
        snapshots = new BatchSnapshot(assembly);
    }

    static BatchClient open(BatchAssembly assembly) {
        return new BatchClient(assembly);
    }

    public BatchPreparing prepare(BatchPreparation request) {
        return freezer.prepare(request);
    }

    public FileCreationPreparation fileCreation(UploadedFile file, FileCreationStage stage) {
        return freezer.fileCreation(file, stage);
    }

    public BatchPreparing prepareCreation(FileCreationPreparation request) {
        return freezer.prepareCreation(request);
    }

    public BatchWriteResult upload(FrozenBatchStage.Upload stage, BatchOptions options) {
        return exchange.write(new BatchExchange.WriteStage(stage, options));
    }

    public BatchWriteResult createFile(FrozenBatchStage.FileCreation stage, BatchOptions options) {
        return exchange.write(new BatchExchange.WriteStage(stage, options));
    }

    public BatchLookup lookup(OriginalBatchStage stage, BatchOptions options) {
        return exchange.lookup(stage, options);
    }

    public BatchStatus status(AcceptedBatch batch, BatchOptions options) {
        return exchange.status(batch, options);
    }

    public BatchRetrieval retrieve(BatchRead request, BatchOptions options) {
        return reader.retrieve(request, options);
    }

    public Bytes saveLookup(FrozenBatchStage stage) {
        return snapshots.save(new BatchSnapshot.SavedBatch.Lookup(stage));
    }

    public Bytes saveUpload(UploadedFile file) {
        return snapshots.save(new BatchSnapshot.SavedBatch.Upload(file));
    }

    public Bytes saveAccepted(AcceptedBatch batch) {
        return snapshots.save(new BatchSnapshot.SavedBatch.Accepted(batch));
    }

    public Bytes saveRead(BatchRead request) {
        return snapshots.save(new BatchSnapshot.SavedBatch.Read(request));
    }

    public BatchCleanup clean(BatchObject object, BatchOptions options) {
        return disposal.clean(object, options);
    }

    public Bytes saveCleanup(BatchObject object) {
        return snapshots.save(new BatchSnapshot.SavedBatch.Cleanup(object));
    }

    public BatchRestoration restore(Bytes snapshot, BatchRecoveryAuthority authority) {
        return snapshots.restore(snapshot, authority);
    }
}
