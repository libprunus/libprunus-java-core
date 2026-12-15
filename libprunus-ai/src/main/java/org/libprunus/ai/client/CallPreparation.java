package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.cache.ScopedRouteKey;
import org.libprunus.ai.catalog.AnswerKind;
import org.libprunus.ai.catalog.CacheUse;
import org.libprunus.ai.catalog.CapabilityScope;
import org.libprunus.ai.catalog.InvocationKind;
import org.libprunus.ai.catalog.MediaKind;
import org.libprunus.ai.catalog.ModelCatalog;
import org.libprunus.ai.catalog.ModelDescription;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.ResourceKind;
import org.libprunus.ai.catalog.ResourceUnit;
import org.libprunus.ai.catalog.ToolCount;
import org.libprunus.ai.catalog.ToolNameInput;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.CacheDomain;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.protocol.ProtocolPlan;
import org.libprunus.ai.protocol.SingleCallProjection;
import org.libprunus.ai.request.AnswerFormat;
import org.libprunus.ai.request.CallRequest;
import org.libprunus.ai.request.CommittedHistory;
import org.libprunus.ai.request.Embedding;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.Generation;
import org.libprunus.ai.request.InstructionBindings;
import org.libprunus.ai.request.RequestAnnotator;
import org.libprunus.ai.request.Reranking;
import org.libprunus.ai.request.SearchRequest;
import org.libprunus.ai.request.SummarySelection;
import org.libprunus.ai.request.ToolOffer;
import org.libprunus.ai.request.ToolReference;
import org.libprunus.ai.request.ToolResult;
import org.libprunus.ai.search.SearchDomains;
import org.libprunus.ai.search.SearchMode;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.text.Utf16;
import org.libprunus.core.text.Utf8;

final class CallPreparation {
    private final ModelCatalog catalog;
    private final Map<ModelIdentity, ProtocolPlan> plans;
    private final InstructionBindings instructions;
    private final Map<CacheDomain, UnaryOperator<Bytes>> digests;
    private final ConstructionBounds bounds;
    private final int frozenRequestBytes;
    private final RequestAnnotator annotator;
    private final CommittedHistory.Issuer histories;
    private final PendingTurns pending;

    CallPreparation(
            ModelCatalog catalog,
            Map<ModelIdentity, ProtocolPlan> plans,
            InstructionBindings instructions,
            Map<CacheDomain, UnaryOperator<Bytes>> digests,
            ConstructionBounds bounds,
            int frozenRequestBytes,
            RequestAnnotator annotator) {
        this.annotator = annotator;
        this.catalog = catalog;
        histories = new CommittedHistory.Issuer(
                model -> catalog.pinned(model).orElseThrow().semantics());
        this.plans = Map.copyOf(plans);
        pending = new PendingTurns(histories, this.plans, bounds, frozenRequestBytes);
        this.instructions = instructions;
        this.digests = Map.copyOf(digests);
        this.bounds = bounds;
        this.frozenRequestBytes = frozenRequestBytes;
    }

    Optional<Bytes> savePending(FrozenCall call, CallResult result) {
        return owns(call) ? pending.save(call, result) : Optional.empty();
    }

    HistoryCommit commitPending(
            Bytes snapshot, HistoryRecoveryAuthority authority, List<ToolResult> tools, List<FunctionTool> functions) {
        return pending.commit(snapshot, authority, tools, functions);
    }

    HistoryCommit commit(HistoryCommitRequest request) {
        var result = owns(request.call)
                ? HistoryCommitter.commit(request, histories, bounds.items(), frozenRequestBytes)
                : new HistoryCommit.Refused(PreparationProblem.HISTORY_UNAVAILABLE, HistoryRefusal.REQUEST);
        if (result instanceof HistoryCommit.Refused refusal) {
            recordRefusal(refusal.problem());
        }
        return result;
    }

    CommittedHistory.Issuer histories() {
        return histories;
    }

    Bytes saveHistory(CommittedHistory history) {
        return histories.save(history, bounds);
    }

    HistoryRestoration restoreHistory(Bytes snapshot, HistoryRecoveryAuthority authority) {
        return histories
                .restore(snapshot, bounds, authority::verified)
                .<HistoryRestoration>map(HistoryRestoration.Restored::new)
                .orElseGet(() -> new HistoryRestoration.Refused(PreparationProblem.HISTORY_UNAVAILABLE));
    }

    FrozenCall owned(FrozenCall call) {
        if (!owns(require(call, "frozen call", DEFAULT))) {
            throw DEFAULT.invalid(RefusalRule.BINDING, "frozen call", "Frozen call belongs to another client");
        }
        return call;
    }

    private boolean owns(FrozenCall call) {
        return catalog.pinned(call.input.plan().model().identity()).orElse(null) == call.description();
    }

    DecodingRestoration restore(DecodingRestoreRequest request) {
        var plan = plans.get(request.route().model());
        var result = plan == null
                ? new DecodingRestoration.Refused(PreparationProblem.HISTORY_UNAVAILABLE)
                : request.restore(plan, bounds);
        if (result instanceof DecodingRestoration.Refused refusal) {
            recordRefusal(refusal.problem());
        }
        return result;
    }

    private sealed interface Resolution {
        record Candidate(
                ModelDescription description,
                SingleCallProjection encoder,
                SingleCallProjection.Input input,
                SingleCallProjection.Budget budget,
                OperationRoute route,
                EffectiveShape shape)
                implements Resolution {}

        record Invalid(PreparationProblem problem) implements Resolution {}
    }

    Preparation prepare(CallRequest request) {
        if (request.original().isPresent()) {
            return refused(PreparationProblem.CALL_INVALID);
        }
        try {
            var annotation = annotator.annotate(request);
            return encode(request.copy().annotation(annotation).build());
        } catch (RuntimeException failure) {
            return refused(PreparationProblem.TRANSPORT_UNREPRESENTABLE);
        }
    }

    Preparation reopen(CallRequest request) {
        if (request.original().isEmpty()) {
            return refused(PreparationProblem.HISTORY_UNAVAILABLE);
        }
        var original = request.original().get();
        var description = catalog.pinned(request.route().model());
        if (description.isEmpty()
                || !description.get().destination().equals(original.destination())
                || !description.get().adapter().equals(original.adapter())
                || !description.get().semantics().equals(original.semantics())) {
            return refused(PreparationProblem.HISTORY_UNAVAILABLE);
        }
        return encode(request);
    }

    private Preparation encode(CallRequest request) {
        var resolved = resolve(request);
        if (resolved instanceof Resolution.Invalid invalid) {
            return refused(invalid.problem());
        }
        var candidate = (Resolution.Candidate) resolved;
        if (request.input() instanceof Reranking ranking) {
            int count = ranking.documents().size();
            if (count > bounds.items() || count > ConstructionBounds.PROFILE.items()) {
                return refused(PreparationProblem.CALL_INVALID);
            }
        }
        try {
            var encoding = request.original().isPresent()
                    ? candidate.encoder.reopen(
                            candidate.input,
                            candidate.budget,
                            request.original().get().wire())
                    : candidate.encoder.encode(candidate.input, candidate.budget);
            return switch (encoding) {
                case SingleCallProjection.Encoding.TooLarge ignored -> refused(PreparationProblem.REQUEST_TOO_LARGE);
                case SingleCallProjection.Encoding.Unsupported ignored ->
                    refused(PreparationProblem.TRANSPORT_UNREPRESENTABLE);
                case SingleCallProjection.Encoding.Encoded encoded -> {
                    var wire = encoded.request();
                    if (wire.body().size() > candidate.budget.maximumBytes()) {
                        yield refused(PreparationProblem.REQUEST_TOO_LARGE);
                    }
                    wire.requireTransportHeaders(bounds);
                    var binding = new FrozenCall.Binding(candidate.description, candidate.input, decoding(candidate));
                    yield new Preparation.Prepared(
                            new FrozenCall(binding, wire, encoded, candidate.budget.maximumBytes()));
                }
            };
        } catch (RuntimeException failure) {
            return refused(PreparationProblem.TRANSPORT_UNREPRESENTABLE);
        }
    }

    private Resolution resolve(CallRequest request) {
        var selection = request.route();
        var plan = plans.get(selection.model());
        if (plan == null || selection.delivery() == Delivery.BATCH) {
            return new Resolution.Invalid(PreparationProblem.CALL_INVALID);
        }
        Operation operation = switch (request.input()) {
            case Generation ignored -> Operation.GENERATE;
            case Reranking ignored -> Operation.RERANK;
            case Embedding ignored -> Operation.EMBED;
        };
        var route = new OperationRoute(operation, selection.delivery(), selection.processing());
        var constraints = plan.model().routes().get(route);
        if (constraints == null) {
            return new Resolution.Invalid(PreparationProblem.CAPABILITY_UNSUPPORTED);
        }
        CacheUse cache = switch (request.cache()) {
            case REUSE -> CacheUse.REUSE;
            case DISABLED -> CacheUse.DISABLED;
        };
        if (!constraints.cache().allowedUses().contains(cache)) {
            return new Resolution.Invalid(PreparationProblem.RETENTION_UNAVAILABLE);
        }
        if (!(plan.projection(route) instanceof SingleCallProjection encoder)) {
            return new Resolution.Invalid(PreparationProblem.TRANSPORT_UNREPRESENTABLE);
        }

        var tools = new TreeMap<String, FunctionTool>();
        List<Bytes> replay = List.of();
        Optional<InvocationKind> invocation = Optional.empty();
        EffectiveShape shape;
        switch (request.input()) {
            case Generation generation -> {
                var problem = checkGeneration(generation, plan, route, tools);
                if (problem != null) {
                    return new Resolution.Invalid(problem);
                }
                replay = histories.replay(generation.history(), plan.model().identity());
                invocation = Optional.of(
                        generation.tools() instanceof ToolOffer.AnswerOnly
                                ? InvocationKind.ANSWER_ONLY
                                : generation.history().turnCount() == 0
                                        ? InvocationKind.INITIAL
                                        : InvocationKind.CONTINUATION);
                shape = new EffectiveShape.Generation(generation.format(), generation.tools());
            }
            case Embedding embedding -> {
                var capability = constraints.embedding().orElse(null);
                if (capability == null
                        || embedding
                                .requestedDimension()
                                .filter(value ->
                                        !capability.requestedDimensions().contains(value))
                                .isPresent()) {
                    return new Resolution.Invalid(PreparationProblem.CAPABILITY_UNSUPPORTED);
                }
                shape = new EffectiveShape.Embedding(
                        embedding.inputs().size(),
                        embedding.requestedDimension().orElse(capability.defaultDimension()));
            }
            case Reranking ranking ->
                shape = new EffectiveShape.Reranking(ranking.documents().size(), ranking.resultLimit());
        }

        var scope = new CapabilityScope(route, invocation);
        var limits = plan.limits(scope);
        long maximum = Math.min(frozenRequestBytes, constraints.transport().encodedRequestBytes());
        for (var limit : limits) {
            if (limit.kind() == ResourceKind.REQUEST && limit.unit() == ResourceUnit.BYTES) {
                maximum = Math.min(maximum, limit.maximum());
            }
        }
        if (plan.physicallyRestricted(scope)) {
            return new Resolution.Invalid(PreparationProblem.TRANSPORT_UNREPRESENTABLE);
        }
        var description = catalog.pinned(selection.model()).orElseThrow();
        var named = tools.entrySet().stream()
                .map(entry -> new SingleCallProjection.NamedTool(entry.getKey(), entry.getValue()))
                .toList();
        try {
            Optional<ProtocolPlan.ProjectedRequest> projected = Optional.empty();
            if (request.input() instanceof Generation) {
                var projection = plan.projectRequest(route, request, Math.toIntExact(maximum));
                if (projection instanceof ProtocolPlan.ProjectionProblem problem) {
                    return new Resolution.Invalid(
                            switch (problem) {
                                case TOO_LARGE -> PreparationProblem.REQUEST_TOO_LARGE;
                                case BINDING_MISMATCH, INVALID -> PreparationProblem.CALL_INVALID;
                            });
                }
                projected = Optional.of((ProtocolPlan.ProjectedRequest) projection);
            }
            var input = new SingleCallProjection.Input(plan, request, projected, named, replay);
            var domain = plan.endpoint().cacheDomain();
            var domainDigest = digests.get(domain);
            var key =
                    domainDigest != null && cache == CacheUse.REUSE && request.input() instanceof Generation generation
                            ? Optional.of(new ScopedRouteKey(
                                    new ScopedRouteKey.Binding(domain, request.partition()),
                                    description,
                                    generation.tools(),
                                    bounds,
                                    domainDigest))
                            : Optional.<ScopedRouteKey>empty();
            var budget = new SingleCallProjection.Budget(Math.toIntExact(maximum), key);
            return new Resolution.Candidate(description, encoder, input, budget, route, shape);
        } catch (RuntimeException failure) {
            return new Resolution.Invalid(PreparationProblem.TRANSPORT_UNREPRESENTABLE);
        }
    }

    private static PreparedDecoding decoding(Resolution.Candidate candidate) {
        var references = HashMap.<String, ToolReference>newHashMap(
                candidate.input.tools().size());
        for (var tool : candidate.input.tools()) {
            references.put(tool.wireName(), tool.definition().reference());
        }
        List<HistoryReference> history = List.of();
        if (candidate.input.request().input() instanceof Generation generation) {
            var committed = generation.history();
            history = IntStream.range(0, committed.turnCount())
                    .mapToObj(ordinal -> new HistoryReference(committed.turnDigest(ordinal)))
                    .toList();
        }
        return new PreparedDecoding(candidate.route, candidate.shape, references, history);
    }

    private @Nullable PreparationProblem checkGeneration(
            Generation value, ProtocolPlan plan, OperationRoute route, Map<String, FunctionTool> tools) {
        ModelRegistration model = plan.model();
        var instruction = value.instruction();
        var expected = instructions.utf8(instruction.version()).orElse(null);
        if (expected == null || !encodesTo(instruction.text(), expected.asReadOnlyBuffer())) {
            return PreparationProblem.CALL_INVALID;
        }
        if (!histories.owns(value.history(), model.identity())) {
            return PreparationProblem.HISTORY_UNAVAILABLE;
        }
        var reasoning = value.reasoning();
        if (!reasoning
                        .effort()
                        .map(model.reasoning().efforts()::contains)
                        .orElse(model.reasoning().mayOmit())
                || reasoning.summary() == SummarySelection.REQUEST
                        && !model.reasoning().summaries()) {
            return PreparationProblem.CAPABILITY_UNSUPPORTED;
        }
        var capabilities = model.toolsAndOutput();
        AnswerKind format = switch (value.format()) {
            case AnswerFormat.Text ignored -> AnswerKind.TEXT;
            case AnswerFormat.JsonText ignored -> AnswerKind.JSON_TEXT;
            case AnswerFormat.JsonObject ignored -> AnswerKind.JSON_OBJECT;
            case AnswerFormat.JsonSchema ignored -> AnswerKind.JSON_SCHEMA;
        };
        if (!capabilities.answers().contains(format)
                || value.format() instanceof AnswerFormat.JsonSchema schema
                        && !capabilities.strictness().contains(schema.strictness())) {
            return PreparationProblem.CAPABILITY_UNSUPPORTED;
        }
        ToolCount count = switch (value.tools()) {
            case ToolOffer.AnswerOnly ignored -> ToolCount.NONE;
            case ToolOffer.Offered offered ->
                offered.tools().isEmpty()
                        ? ToolCount.NONE
                        : switch (offered.selection()) {
                            case SINGLE -> ToolCount.SINGLE;
                            case PARALLEL -> ToolCount.PARALLEL;
                        };
        };
        if (!capabilities.tools().contains(count)) {
            return PreparationProblem.CAPABILITY_UNSUPPORTED;
        }
        if (value.tools() instanceof ToolOffer.Offered offered) {
            if (offered.tools().size() > bounds.items()) {
                return PreparationProblem.SCHEMA_OR_TOOL_LIMIT;
            }
            for (var tool : offered.tools()) {
                if (!capabilities.strictness().contains(tool.strictness())) {
                    return PreparationProblem.SCHEMA_OR_TOOL_LIMIT;
                }
                var key = new ToolNameInput(tool.name(), tool.reference().contentHash(), bounds);
                if (tools.putIfAbsent(catalog.toolName(model.namingRule(), key), tool) != null) {
                    return PreparationProblem.SCHEMA_OR_TOOL_LIMIT;
                }
            }
        }
        for (var media : value.media()) {
            MediaKind kind = MediaKind.forMime(media.type().mime());
            if (kind == null || !capabilities.media().contains(kind)) {
                return PreparationProblem.CAPABILITY_UNSUPPORTED;
            }
            if (!digest(media.content()).equals(media.contentHash())) {
                return PreparationProblem.CALL_INVALID;
            }
        }
        return switch (value.search()) {
            case SearchRequest.Off ignored -> null;
            case SearchRequest.OnDemand search -> searchProblem(plan, route, search.mode(), search.domains(), false);
            case SearchRequest.Forced search -> searchProblem(plan, route, search.mode(), search.domains(), true);
            case SearchRequest.Available search -> availableProblem(plan, route, search);
        };
    }

    private static boolean encodesTo(String text, ByteBuffer expected) {
        int position = 0;
        for (int index = 0; index < text.length(); ) {
            int scalar = text.codePointAt(index);
            index += Character.charCount(scalar);
            int width = Utf8.width(scalar);
            if (!Utf16.isScalar(scalar) || width > expected.limit() - position) {
                return false;
            }
            for (int part = 0; part < width; part++) {
                int payload = scalar >>> 6 * (width - 1 - part);
                int actual = part > 0 ? 0x80 | payload & 0x3F : width == 1 ? payload : leadMark(width) | payload;
                if (expected.get(position++) != (byte) actual) {
                    return false;
                }
            }
        }
        return position == expected.limit();
    }

    private static int leadMark(int width) {
        return 0xFF00 >> width & 0xFF;
    }

    private static @Nullable PreparationProblem availableProblem(
            ProtocolPlan plan, OperationRoute route, SearchRequest.Available available) {
        for (var entry : available.modes().entrySet()) {
            var problem = searchProblem(plan, route, entry.getKey(), entry.getValue(), available.forced());
            if (problem != null) {
                return problem;
            }
        }
        return null;
    }

    private static @Nullable PreparationProblem searchProblem(
            ProtocolPlan plan, OperationRoute route, SearchMode mode, SearchDomains requested, boolean force) {
        var search = plan.model().search();
        var registered = search.domains().get(mode);
        if (registered == null || force && !search.canForceSearch()) {
            return PreparationProblem.CAPABILITY_UNSUPPORTED;
        }
        if (registered instanceof SearchDomains.Named restricted
                && (!(requested instanceof SearchDomains.Named named)
                        || !restricted.domains().containsAll(named.domains()))) {
            return PreparationProblem.CAPABILITY_UNSUPPORTED;
        }
        var support = plan.routeSupport(route);
        return (force ? support.forcedSearchModes() : support.encodableSearchModes()).contains(mode)
                ? null
                : PreparationProblem.TRANSPORT_UNREPRESENTABLE;
    }

    static Bytes digest(Bytes bytes) {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            hash.update(bytes.asReadOnlyBuffer());
            return Bytes.copyOf(hash.digest());
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static Preparation.Refused refused(PreparationProblem problem) {
        recordRefusal(problem);
        return new Preparation.Refused(problem);
    }

    static void recordRefusal(PreparationProblem problem) {
        RuleRefusal.record(RefusalRule.CONSTRAINT, problem.name());
    }
}
