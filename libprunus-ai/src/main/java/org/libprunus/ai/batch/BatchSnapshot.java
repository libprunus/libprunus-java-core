package org.libprunus.ai.batch;

import static org.libprunus.ai.batch.BatchSnapshotCodec.ENVELOPE;
import static org.libprunus.ai.batch.BatchSnapshotCodec.malformed;
import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.snapshot.SnapshotCodec.HEADER_BYTES;

import java.util.Optional;
import java.util.function.Supplier;
import org.libprunus.ai.batch.BatchSnapshotCodec.Input;
import org.libprunus.ai.batch.BatchSnapshotCodec.Output;
import org.libprunus.ai.batch.BatchSnapshotTags.LocatorTag;
import org.libprunus.ai.batch.BatchSnapshotTags.ObjectKindTag;
import org.libprunus.ai.batch.BatchSnapshotTags.StageKindTag;
import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.ai.catalog.AdapterName;
import org.libprunus.ai.catalog.AdapterVersion;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.identity.AccountId;
import org.libprunus.ai.identity.BatchStageId;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.EndpointId;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProcessingId;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.ai.identity.ReceiverId;
import org.libprunus.ai.identity.RemoteBatchId;
import org.libprunus.ai.identity.RemoteFileId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.snapshot.SnapshotCodec;
import org.libprunus.core.bytes.Bytes;

final class BatchSnapshot {

    private static final int MAGIC = 0x50424154;
    private static final short VERSION = 1;
    private static final SnapshotCodec.EnvelopeFormat FORMAT = new SnapshotCodec.EnvelopeFormat(MAGIC, VERSION);
    private final BatchAssembly assembly;

    BatchSnapshot(BatchAssembly assembly) {
        this.assembly = assembly;
    }

    Bytes save(SavedBatch original) {
        int maximum = assembly.bounds().batchSnapshotBytes();
        if (maximum <= HEADER_BYTES) {
            throw SnapshotCodec.exceeded(ENVELOPE);
        }
        var output = new Output(maximum - HEADER_BYTES, assembly.bounds());
        BatchRecoveryPurpose purpose = switch (original) {
            case SavedBatch.Lookup lookup -> {
                var stage = lookup.stage();
                var fields = BatchStageFields.of(stage);
                var facts = fields.original().lookupFacts().orElseThrow();
                writeStage(output, fields.original());
                BatchSnapshotManifest.write(output, facts.manifest());
                output.optionalTime(facts.manifest().earliestMemberStart());
                output.bytes(facts.requestDigest());
                switch (stage) {
                    case FrozenBatchStage.Upload ignored -> output.bytes(facts.fileDigest());
                    case FrozenBatchStage.FileCreation creation -> {
                        var file = creation.file();
                        output.text(file.upload().stage().text());
                        output.text(file.id().text());
                        output.bytes(file.fileDigest());
                    }
                }
                yield BatchRecoveryPurpose.LOOKUP;
            }
            case SavedBatch.Upload upload -> {
                var file = upload.file();
                writeStage(output, file.upload());
                BatchSnapshotManifest.write(output, file.manifest());
                output.optionalTime(file.notAfter());
                output.bytes(file.fileDigest());
                writeObject(output, file.cleanupTarget());
                output.text(file.submissionProof().exchange().text());
                output.blob(file.submissionProof().evidence());
                yield BatchRecoveryPurpose.UPLOADED_FILE;
            }
            case SavedBatch.Accepted accepted -> {
                writeAccepted(output, accepted.batch());
                yield BatchRecoveryPurpose.ACCEPTED_BATCH;
            }
            case SavedBatch.Cleanup cleanup -> {
                writeStage(output, cleanup.object().original());
                writeObject(output, cleanup.object());
                yield BatchRecoveryPurpose.CLEANUP;
            }
            case SavedBatch.Read read -> {
                var request = read.request();
                writeAccepted(output, request.batch());
                writeObject(output, request.object());
                output.number(request.checkpoint().recordsRead());
                output.bytes(request.checkpoint().verifiedPrefix());
                var reserved = request.reserved();
                output.text(reserved.attempt().text());
                output.text(reserved.permit().text());
                output.text(reserved.fence().text());
                output.number(reserved.limit().bytes());
                output.integer(reserved.limit().records());
                yield BatchRecoveryPurpose.RETRIEVAL;
            }
        };
        return SnapshotCodec.envelope(FORMAT, purpose.tag(), output.seal(), maximum);
    }

    BatchRestoration restore(Bytes snapshot, BatchRecoveryAuthority authority) {
        require(snapshot, "batch snapshot", DEFAULT);
        require(authority, "batch recovery authority", DEFAULT);
        if (snapshot.size() > assembly.bounds().batchSnapshotBytes()) {
            return rejected(RefusalRule.LIMIT_EXCEEDED, ENVELOPE);
        }
        var decoded = SnapshotCodec.open(snapshot, FORMAT);
        if (decoded.isEmpty()) {
            return rejected(RefusalRule.CONTAINER_FORMAT, ENVELOPE);
        }
        var envelope = decoded.get();
        if (envelope.version() != FORMAT.version()) {
            return rejected(RefusalRule.FORMAT, "batch snapshot version");
        }
        BatchRecoveryPurpose purpose;
        StageBinding binding;
        Supplier<BatchRestoration> issue;
        Optional<BatchAssembly.Profile> profile;
        try {
            purpose = BatchRecoveryPurpose.fromTag(Byte.toUnsignedInt(envelope.tag()));
            var input = new Input(envelope.payload(), assembly.bounds());
            binding = readStage(input);
            var original = binding.original;
            profile = assembly.profile(original);
            issue = switch (purpose) {
                case CLEANUP -> {
                    var object = readObject(input, original, true);
                    yield () -> new BatchRestoration.Cleanup(object);
                }
                default ->
                    readManifestPayload(
                            input,
                            original,
                            purpose,
                            profile.map(assembly::maximumMembers)
                                    .orElse(assembly.bounds().items()));
            };
            if (input.remaining() != 0) {
                return rejected(RefusalRule.CONTAINER_FORMAT, ENVELOPE);
            }
        } catch (RuntimeException failure) {
            return rejected(RefusalRule.CONTAINER_FORMAT, ENVELOPE);
        }
        try {
            if (!authority.verified(snapshot, purpose)) {
                return rejected(RefusalRule.AUTHORITY_FAILURE, ENVELOPE);
            }
            if (profile.isEmpty()
                    || !profile.get().plan().protocol().equals(binding.protocol)
                    || !profile.get().plan().adapter().equals(binding.adapter)) {
                return rejected(RefusalRule.BINDING, ENVELOPE);
            }
            BatchRestoration restoration;
            try {
                restoration = issue.get();
            } catch (IllegalArgumentException failure) {
                return rejected(RefusalRule.BINDING, ENVELOPE);
            }
            if (hasUnverifiedLocator(restoration, binding, authority)
                    || (restoration instanceof BatchRestoration.Accepted accepted
                            && !verifiedAcceptance(accepted.batch(), profile.get()))
                    || (restoration instanceof BatchRestoration.Read read
                            && !verifiedAcceptance(read.request().batch(), profile.get()))) {
                return rejected(RefusalRule.BINDING, ENVELOPE);
            }
            return restoration;
        } catch (RuntimeException failure) {
            return rejected(RefusalRule.AUTHORITY_FAILURE, ENVELOPE);
        }
    }

    private Supplier<BatchRestoration> readManifestPayload(
            Input input, OriginalBatchStage original, BatchRecoveryPurpose purpose, int maximumMembers) {
        var manifest = BatchSnapshotManifest.read(input, original, maximumMembers);
        return switch (purpose) {
            case LOOKUP -> readLookup(input, original, manifest);
            case UPLOADED_FILE -> readUpload(input, original, manifest);
            case ACCEPTED_BATCH -> {
                var accepted = readAccepted(input, original, manifest);
                yield () -> new BatchRestoration.Accepted(accepted.get());
            }
            case RETRIEVAL -> readRetrieval(input, original, readAccepted(input, original, manifest));
            case CLEANUP -> throw malformed();
        };
    }

    private static boolean hasUnverifiedLocator(
            BatchRestoration restoration, StageBinding binding, BatchRecoveryAuthority authority) {
        BatchObject object = switch (restoration) {
            case BatchRestoration.Cleanup cleanup -> cleanup.object();
            case BatchRestoration.Upload upload -> upload.file().cleanupTarget();
            case BatchRestoration.Read read -> read.request().object();
            case BatchRestoration.Lookup ignored -> null;
            case BatchRestoration.Accepted ignored -> null;
            case BatchRestoration.Refused ignored -> null;
        };
        return object != null
                && object.locator() instanceof ObjectLocator.Immutable
                && !authority.verifiedImmutable(binding.protocol, binding.adapter, object);
    }

    private boolean verifiedAcceptance(AcceptedBatch batch, BatchAssembly.Profile profile) {
        var window = profile.constraints().batch().orElseThrow().resultWindow();
        var acceptance = new BatchAcceptance(batch.creation(), batch.id(), window);
        return assembly.reads().accepted(acceptance) instanceof BatchAcceptanceReading.Recorded recorded
                && recorded.timing().acceptedAt().equals(batch.timing().acceptedAt())
                && recorded.timing().resultDeadline().equals(batch.timing().resultDeadline())
                && acceptance.matches(recorded.timing());
    }

    private void writeAccepted(Output output, AcceptedBatch batch) {
        writeStage(output, batch.creation());
        BatchSnapshotManifest.write(output, batch.manifest());
        output.text(batch.id().text());
        output.time(batch.timing().acceptedAt());
        output.time(batch.timing().resultDeadline());
    }

    private void writeStage(Output output, OriginalBatchStage original) {
        var profile = assembly.profile(original).orElseThrow(() -> malformed());
        var destination = original.destination();
        output.tag(StageKindTag.of(original.kind()));
        output.text(original.stage().text());
        output.model(original.model());
        output.text(destination.endpoint().text());
        output.text(destination.receiver().text());
        output.text(destination.account().text());
        output.text(original.route().processing().text());
        output.text(profile.plan().protocol().text());
        output.text(profile.plan().adapter().name().text());
        output.text(profile.plan().adapter().version().text());
        output.bytes(original.manifestDigest());
    }

    private static StageBinding readStage(Input input) {
        var bounds = input.bounds();
        var kind = StageKindTag.fromTag(input.tag()).kind();
        var stage = new BatchStageId(input.text(), bounds);
        var model = input.model();
        var destination = new DestinationBinding(
                new EndpointId(input.text(), bounds),
                new ReceiverId(input.text(), bounds),
                new AccountId(input.text(), bounds));
        var route = new OperationRoute(Operation.GENERATE, Delivery.BATCH, new ProcessingId(input.text(), bounds));
        var protocol = new ProtocolId(input.text(), bounds);
        var adapter =
                new AdapterIdentity(new AdapterName(input.text(), bounds), new AdapterVersion(input.text(), bounds));
        return new StageBinding(
                new OriginalBatchStage(stage, model, destination, route, input.digest(), kind), protocol, adapter);
    }

    private static void writeObject(Output output, BatchObject object) {
        output.tag(ObjectKindTag.of(object.kind()));
        output.text(object.id());
        var locator = object.locator();
        output.tag(LocatorTag.of(locator));
        switch (locator) {
            case ObjectLocator.Versioned versioned ->
                output.text(versioned.version().text());
            case ObjectLocator.Immutable ignored -> {}
        }
    }

    private static BatchObject readObject(Input input, OriginalBatchStage original, boolean cleanupOnly) {
        var kind = ObjectKindTag.fromTag(input.tag()).kind();
        String id = input.externalText();
        ObjectLocator locator = switch (LocatorTag.fromTag(input.tag())) {
            case VERSIONED -> new ObjectLocator.Versioned(new ObjectVersion(input.text(), input.bounds()));
            case IMMUTABLE -> new ObjectLocator.Immutable();
        };
        return new BatchObject(original, kind, id, locator, input.bounds(), cleanupOnly);
    }

    private static Supplier<BatchRestoration> readLookup(
            Input input, OriginalBatchStage original, BatchSnapshotManifest payload) {
        var cutoff = input.optionalTime();
        var requestDigest = input.digest();
        Supplier<OriginalBatchStage.LookupFacts> lookup = switch (original.kind()) {
            case UPLOAD -> {
                var digest = input.digest();
                yield () -> new OriginalBatchStage.UploadFacts(payload.verified(digest), requestDigest, digest);
            }
            case FILE_CREATION -> {
                var upload = new OriginalBatchStage.UploadBinding(
                        new BatchStageId(input.text(), input.bounds()),
                        new RemoteFileId(input.externalText(), input.bounds()),
                        input.digest());
                yield () ->
                        new OriginalBatchStage.CreationFacts(payload.verified(upload.digest()), requestDigest, upload);
            }
        };
        return () -> {
            var facts = lookup.get();
            facts.manifest().requireCutoff(cutoff);
            return new BatchRestoration.Lookup(original.forLookup(facts));
        };
    }

    private static Supplier<BatchRestoration> readUpload(
            Input input, OriginalBatchStage original, BatchSnapshotManifest payload) {
        var cutoff = input.optionalTime();
        var digest = input.digest();
        var object = readObject(input, original, false);
        var exchange = new ExchangeId(input.text(), input.bounds());
        var evidence = input.blob();
        var id = new RemoteFileId(object.id(), input.bounds());
        return () -> new BatchRestoration.Upload(new UploadedFile(
                id,
                original,
                digest,
                object,
                new UploadSubmissionProof(original, exchange, evidence),
                payload.verified(digest),
                cutoff));
    }

    private static Supplier<AcceptedBatch> readAccepted(
            Input input, OriginalBatchStage original, BatchSnapshotManifest payload) {
        var id = new RemoteBatchId(input.externalText(), input.bounds());
        var acceptedAt = input.time();
        var deadline = input.time();
        return () -> new AcceptedBatch(
                id,
                original,
                payload.accepted(),
                AcceptanceTiming.builder()
                        .acceptedAt(acceptedAt)
                        .resultDeadline(deadline)
                        .build());
    }

    private static Supplier<BatchRestoration> readRetrieval(
            Input input, OriginalBatchStage original, Supplier<AcceptedBatch> accepted) {
        var object = readObject(input, original, false);
        var checkpoint = new ReadCheckpoint(object, input.positiveOrZeroLong(), input.digest());
        var reservation = ReadReservation.builder()
                .attempt(new ReadAttemptId(input.text(), input.bounds()))
                .permit(new ReadPermitId(input.text(), input.bounds()))
                .fence(new ReadFenceId(input.text(), input.bounds()))
                .limit(new RetrievalLimit(input.positiveOrZeroLong(), input.count()))
                .build();
        return () -> {
            var batch = accepted.get();
            return new BatchRestoration.Read(BatchRead.builder()
                    .batch(batch)
                    .object(object)
                    .checkpoint(checkpoint)
                    .reserved(reservation)
                    .resultDeadline(batch.timing().resultDeadline())
                    .build());
        };
    }

    private static BatchRestoration.Refused rejected(RefusalRule rule, String subject) {
        DEFAULT.logRefusal(rule, subject);
        return new BatchRestoration.Refused();
    }

    private record StageBinding(OriginalBatchStage original, ProtocolId protocol, AdapterIdentity adapter) {}

    sealed interface SavedBatch {

        record Cleanup(BatchObject object) implements SavedBatch {
            public Cleanup {
                require(object, "cleanup object", DEFAULT);
            }
        }

        record Lookup(FrozenBatchStage stage) implements SavedBatch {
            public Lookup {
                require(stage, "frozen batch stage", DEFAULT);
            }
        }

        record Upload(UploadedFile file) implements SavedBatch {
            public Upload {
                require(file, "uploaded file", DEFAULT);
            }
        }

        record Accepted(AcceptedBatch batch) implements SavedBatch {
            public Accepted {
                require(batch, "accepted batch", DEFAULT);
            }
        }

        record Read(BatchRead request) implements SavedBatch {
            public Read {
                require(request, "batch read", DEFAULT);
            }
        }
    }
}
