package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.identity.BatchStageId;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.bytes.Bytes;

public final class OriginalBatchStage {

    private final BatchStageId stage;
    private final ModelIdentity model;
    private final DestinationBinding destination;
    private final OperationRoute route;
    private final Bytes manifestDigest;
    private final BatchStageKind kind;
    private final @Nullable LookupFacts lookupFacts;

    OriginalBatchStage(
            BatchStageId stage,
            ModelIdentity model,
            DestinationBinding destination,
            OperationRoute route,
            Bytes manifestDigest,
            BatchStageKind kind) {
        this(stage, model, destination, route, manifestDigest, kind, null);
    }

    private OriginalBatchStage(
            BatchStageId stage,
            ModelIdentity model,
            DestinationBinding destination,
            OperationRoute route,
            Bytes manifestDigest,
            BatchStageKind kind,
            @Nullable LookupFacts lookupFacts) {
        this.stage = require(stage, "stage", DEFAULT);
        this.model = require(model, "model", DEFAULT);
        this.destination = require(destination, "destination", DEFAULT);
        this.route = require(route, "original batch route", DEFAULT);
        this.manifestDigest = require(manifestDigest, "manifest digest", DEFAULT);
        this.kind = require(kind, "kind", DEFAULT);
        this.lookupFacts = lookupFacts;
        DEFAULT.requireSha256(manifestDigest, "manifest digest");
        DEFAULT.requireCondition(
                route.delivery() == Delivery.BATCH && route.operation() == Operation.GENERATE,
                "original batch route",
                RefusalRule.BINDING,
                "Original batch route must support batch generation");
    }

    public BatchStageId stage() {
        return stage;
    }

    public ModelIdentity model() {
        return model;
    }

    public DestinationBinding destination() {
        return destination;
    }

    OperationRoute route() {
        return route;
    }

    public Bytes manifestDigest() {
        return manifestDigest;
    }

    public BatchStageKind kind() {
        return kind;
    }

    OriginalBatchStage forLookup(LookupFacts facts) {
        DEFAULT.requireCondition(
                kind == facts.kind() && manifestDigest.equals(facts.manifest().digest()),
                "batch lookup facts",
                RefusalRule.BINDING,
                "Lookup facts must match the original stage and manifest");
        return new OriginalBatchStage(stage, model, destination, route, manifestDigest, kind, facts);
    }

    Optional<LookupFacts> lookupFacts() {
        return Optional.ofNullable(lookupFacts);
    }

    sealed interface LookupFacts {
        BatchManifest manifest();

        Bytes requestDigest();

        Bytes fileDigest();

        BatchStageKind kind();
    }

    record UploadFacts(BatchManifest manifest, Bytes requestDigest, Bytes fileDigest) implements LookupFacts {
        @Override
        public BatchStageKind kind() {
            return BatchStageKind.UPLOAD;
        }
    }

    record CreationFacts(BatchManifest manifest, Bytes requestDigest, UploadBinding upload) implements LookupFacts {
        @Override
        public BatchStageKind kind() {
            return BatchStageKind.FILE_CREATION;
        }

        @Override
        public Bytes fileDigest() {
            return upload.digest();
        }
    }

    record UploadBinding(BatchStageId stage, org.libprunus.ai.identity.RemoteFileId file, Bytes digest) {}

    void requireCreationFrom(UploadedFile file) {
        OriginalBatchStage upload = require(file, "uploaded file", DEFAULT).upload();
        DEFAULT.requireCondition(
                kind == BatchStageKind.FILE_CREATION
                        && !stage.equals(upload.stage)
                        && model.equals(upload.model)
                        && destination.equals(upload.destination)
                        && route.equals(upload.route)
                        && manifestDigest.equals(upload.manifestDigest)
                        && lookupFacts()
                                .map(facts -> facts instanceof CreationFacts creation
                                        && creation.upload().file().equals(file.id())
                                        && creation.upload().stage().equals(upload.stage)
                                        && creation.fileDigest().equals(file.fileDigest()))
                                .orElse(true),
                "file creation stage",
                RefusalRule.BINDING,
                "File creation stage must match the original upload");
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof OriginalBatchStage value
                && stage.equals(value.stage)
                && model.equals(value.model)
                && destination.equals(value.destination)
                && route.equals(value.route)
                && manifestDigest.equals(value.manifestDigest)
                && kind == value.kind;
    }

    @Override
    public int hashCode() {
        int hash = 31 * stage.hashCode() + model.hashCode();
        hash = 31 * hash + destination.hashCode();
        hash = 31 * hash + route.hashCode();
        hash = 31 * hash + manifestDigest.hashCode();
        return 31 * hash + kind.hashCode();
    }
}
