package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.ArrayList;
import java.util.HashSet;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.protocol.BatchProtocol;
import org.libprunus.ai.protocol.BlockEncoding;
import org.libprunus.ai.protocol.ProtocolPlan;
import org.libprunus.ai.request.Generation;
import org.libprunus.ai.request.SearchRequest;
import org.libprunus.ai.request.ToolOffer;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.bytes.BytesBuilder;
import org.libprunus.json.JsonLimits;

final class BatchFreezer {

    private final BatchAssembly assembly;

    BatchFreezer(BatchAssembly assembly) {
        this.assembly = assembly;
    }

    BatchPreparing prepare(BatchPreparation request) {
        require(request, "batch preparation", DEFAULT);
        var initial = request.members().getFirst().request();
        var selection = initial.route();
        var route = new OperationRoute(Operation.GENERATE, Delivery.BATCH, selection.processing());
        var profile = assembly.profile(selection.model(), route);
        if (profile.isEmpty()) {
            return refused(request, BatchPreparationProblem.CAPABILITY_UNSUPPORTED);
        }
        var registered = profile.orElseThrow();
        int maximumMembers = assembly.maximumMembers(registered);
        int count = request.members().size();
        if (count > maximumMembers) {
            return refused(request, BatchPreparationProblem.LIMIT_EXCEEDED);
        }
        var seen = new HashSet<>();
        for (BatchInput member : request.members()) {
            var call = member.request();
            if (!seen.add(member.id())) {
                return refused(request, BatchPreparationProblem.DUPLICATE_MEMBER);
            }
            if (call.route().delivery() != Delivery.BATCH) {
                return refused(request, BatchPreparationProblem.CAPABILITY_UNSUPPORTED);
            }
            if (!selection.model().equals(call.route().model())
                    || !selection.processing().equals(call.route().processing())
                    || !initial.partition().equals(call.partition())) {
                return refused(request, BatchPreparationProblem.BINDING_MISMATCH);
            }
            if (!(call.input() instanceof Generation generation)
                    || !(generation.tools() instanceof ToolOffer.AnswerOnly)
                    || !(generation.search() instanceof SearchRequest.Off)
                    || generation.history().turnCount() != 0) {
                return refused(request, BatchPreparationProblem.MEMBER_INVALID);
            }
        }
        if (initial.partition().isPresent()) {
            return refused(request, BatchPreparationProblem.CAPABILITY_UNSUPPORTED);
        }
        try {
            return freeze(request, route, registered, maximumMembers);
        } catch (BatchFileBody.CapacityExceeded failure) {
            return refused(request, new BatchPreparing.Refused(BatchPreparationProblem.LIMIT_EXCEEDED));
        } catch (RuntimeException failure) {
            return refused(request, BatchPreparationProblem.MEMBER_INVALID);
        }
    }

    private BatchPreparing freeze(
            BatchPreparation request, OperationRoute route, BatchAssembly.Profile profile, int maximumMembers) {
        int uploadCap = (int) Math.min(profile.constraints().transport().encodedRequestBytes(), Bytes.MAXIMUM_SIZE);
        int lineCap = Math.min(uploadCap, JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS);
        int fileCap = Math.min(uploadCap, assembly.bounds().batchFileBytes());
        var builder = BytesBuilder.withCapacityHint(0, fileCap);
        var members = new ArrayList<BatchManifest.MemberFacts>(request.members().size());
        for (BatchInput input : request.members()) {
            int available = Math.min(lineCap, fileCap - builder.size());
            if (available <= 1) {
                throw BatchFileBody.exceeded();
            }
            var call = input.request();
            var result = profile.plan().projectRequest(route, call, available - 1);
            if (result instanceof ProtocolPlan.ProjectionProblem problem) {
                return refused(
                        request,
                        switch (problem) {
                            case INVALID -> BatchPreparationProblem.MEMBER_INVALID;
                            case TOO_LARGE -> BatchPreparationProblem.LIMIT_EXCEEDED;
                            case BINDING_MISMATCH -> BatchPreparationProblem.BINDING_MISMATCH;
                        });
            }
            var projection = (ProtocolPlan.ProjectedRequest) result;
            var encoding = profile.codec().encodeMember(input.id(), projection, available - 1);
            if (encoding instanceof BlockEncoding.Problem problem) {
                return refused(
                        request,
                        switch (problem) {
                            case TOO_LARGE -> BatchPreparationProblem.LIMIT_EXCEEDED;
                            case INVALID -> BatchPreparationProblem.MEMBER_INVALID;
                            case BINDING_MISMATCH -> BatchPreparationProblem.BINDING_MISMATCH;
                        });
            }
            Bytes line = ((BlockEncoding.Written) encoding).bytes();
            if (line.size() == 0) {
                return refused(request, BatchPreparationProblem.MEMBER_INVALID);
            }
            if (line.size() >= available) {
                return refused(request, BatchPreparationProblem.LIMIT_EXCEEDED);
            }
            BatchFileBody.appendLine(builder, line);
            members.add(new BatchManifest.MemberFacts(
                    new BatchMember(input.id(), members.size()),
                    new BatchProtocol.MemberDecoding(projection.format(), projection.maximumOutputTokens()),
                    call.notAfter()));
        }
        Bytes file = builder.seal();
        Bytes digest = BatchFileBody.digest(file);
        FrozenRequest encoded = BatchFileBody.multipart(
                new BatchFileBody.File(file, digest), profile.codec(), uploadCap, assembly.bounds());
        var manifest = BatchManifest.freeze(request.id(), digest, members, maximumMembers, route);
        var stage = new OriginalBatchStage(
                request.stage(),
                profile.plan().model().identity(),
                profile.plan().endpoint().destination(),
                route,
                manifest.digest(),
                BatchStageKind.UPLOAD);
        var facts = new OriginalBatchStage.UploadFacts(manifest, BatchFileBody.digest(encoded.body()), digest);
        var frozen = new FrozenBatchStage.Upload(new BatchStageFields(stage, facts, encoded));
        var ready = (BatchPhase.UploadReady)
                BatchPhase.advance(new BatchPhase.ManifestPending(request), new BatchPhase.PreparedUpload(frozen));
        return new BatchPreparing.Prepared(ready.stage());
    }

    FileCreationPreparation fileCreation(UploadedFile file, FileCreationStage stage) {
        require(stage, "file creation stage", DEFAULT);
        OriginalBatchStage upload = require(file, "uploaded file", DEFAULT).upload();
        var original = new OriginalBatchStage(
                stage.id(),
                upload.model(),
                upload.destination(),
                upload.route(),
                upload.manifestDigest(),
                BatchStageKind.FILE_CREATION);
        return new FileCreationPreparation(original, file, stage);
    }

    BatchPreparing prepareCreation(FileCreationPreparation request) {
        require(request, "file creation preparation", DEFAULT);
        UploadedFile file = request.file();
        BatchPhase.VerifiedFile current = new BatchPhase.VerifiedFile(file);
        var profile = assembly.profile(request.original());
        BatchPreparationProblem problem;
        if (profile.isEmpty()) {
            problem = BatchPreparationProblem.CAPABILITY_UNSUPPORTED;
        } else if (!file.notAfter().equals(request.assertion().earliestMemberStart())) {
            problem = BatchPreparationProblem.BINDING_MISMATCH;
        } else {
            var selected = profile.orElseThrow();
            FrozenRequest body;
            try {
                body = selected.codec().encodeCreation(file.id());
            } catch (BatchFileBody.CapacityExceeded failure) {
                return new BatchPreparing.Refused(BatchPreparationProblem.LIMIT_EXCEEDED);
            } catch (RuntimeException failure) {
                return refusal(BatchPreparationProblem.BINDING_MISMATCH);
            }
            if (body == null || body.body().size() == 0) {
                return refusal(BatchPreparationProblem.BINDING_MISMATCH);
            }
            if (body.body().size() <= selected.constraints().transport().encodedRequestBytes()) {
                var upload = new OriginalBatchStage.UploadBinding(file.upload().stage(), file.id(), file.fileDigest());
                var facts = new OriginalBatchStage.CreationFacts(
                        file.manifest(), BatchFileBody.digest(body.body()), upload);
                var stage =
                        new FrozenBatchStage.FileCreation(new BatchStageFields(request.original(), facts, body), file);
                var ready =
                        (BatchPhase.CreationReady) BatchPhase.advance(current, new BatchPhase.PreparedCreation(stage));
                return new BatchPreparing.Prepared(ready.stage());
            }
            problem = BatchPreparationProblem.LIMIT_EXCEEDED;
        }
        return refusal(problem);
    }

    private static BatchPreparing.Refused refusal(BatchPreparationProblem problem) {
        var rule = switch (problem) {
            case MEMBER_INVALID -> RefusalRule.INVALID_INPUT;
            case DUPLICATE_MEMBER -> RefusalRule.DUPLICATE;
            case LIMIT_EXCEEDED -> RefusalRule.LIMIT_EXCEEDED;
            case BINDING_MISMATCH -> RefusalRule.BINDING;
            case CAPABILITY_UNSUPPORTED -> RefusalRule.OPERATION;
        };
        DEFAULT.logRefusal(rule, "batch preparation");
        return new BatchPreparing.Refused(problem);
    }

    private static BatchPreparing.Refused refused(BatchPreparation request, BatchPreparationProblem problem) {
        return refused(request, refusal(problem));
    }

    private static BatchPreparing.Refused refused(BatchPreparation request, BatchPreparing.Refused refusal) {
        return ((BatchPhase.PreparationRefused) BatchPhase.advance(
                        new BatchPhase.ManifestPending(request), new BatchPhase.PreparationFailed(refusal)))
                .refusal();
    }
}
