package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.protocol.ProtocolPlan;
import org.libprunus.ai.protocol.SingleCallProjection.OriginalEvidenceReader;
import org.libprunus.ai.protocol.SingleCallProjection.OriginalShape;
import org.libprunus.ai.request.RouteSelection;
import org.libprunus.core.bytes.Bytes;

public record DecodingRestoreRequest(
        RouteSelection route, EffectiveShape shape, DecodingBindings bindings, OriginalDecodingEvidence evidence) {
    public DecodingRestoreRequest {
        require(route, "original route", DEFAULT);
        require(shape, "effective shape", DEFAULT);
        require(bindings, "decoding bindings", DEFAULT);
        require(evidence, "original evidence", DEFAULT);
    }

    DecodingRestoration restore(ProtocolPlan plan, ConstructionBounds bounds) {
        Operation operation = switch (shape) {
            case EffectiveShape.Generation ignored -> Operation.GENERATE;
            case EffectiveShape.Embedding ignored -> Operation.EMBED;
            case EffectiveShape.Reranking ignored -> Operation.RERANK;
        };
        var selected = new OperationRoute(operation, route.delivery(), route.processing());
        if (!plan.model().routes().containsKey(selected)
                || bindings.tools().size() > bounds.items()
                || bindings.history().size() > bounds.items()
                || operation != Operation.GENERATE
                        && (!bindings.tools().isEmpty() || !bindings.history().isEmpty())) {
            return new DecodingRestoration.Refused(PreparationProblem.CALL_INVALID);
        }
        if (!(plan.projection(selected) instanceof OriginalEvidenceReader reader)) {
            return new DecodingRestoration.Refused(PreparationProblem.HISTORY_UNAVAILABLE);
        }
        OriginalShape original;
        try {
            original = reader.read(
                    plan, selected, evidence.exchange(), evidence.protocol().encoding());
        } catch (RuntimeException unavailable) {
            return new DecodingRestoration.Refused(PreparationProblem.HISTORY_UNAVAILABLE);
        }
        if (original == null || original == OriginalShape.Failure.UNAVAILABLE) {
            return new DecodingRestoration.Refused(PreparationProblem.HISTORY_UNAVAILABLE);
        }
        boolean matches = switch (original) {
            case OriginalShape.Generation saved ->
                shape instanceof EffectiveShape.Generation generation
                        && saved.format().equals(generation.format())
                        && saved.offer().equals(generation.tools())
                        && saved.tools().equals(bindings.tools())
                        && matchesHistory(saved.history());
            case OriginalShape.Embedding saved ->
                shape instanceof EffectiveShape.Embedding embedding
                        && saved.inputCount() == embedding.inputCount()
                        && saved.dimension() == embedding.dimension();
            case OriginalShape.Reranking saved ->
                shape instanceof EffectiveShape.Reranking ranking
                        && saved.inputCount() == ranking.inputCount()
                        && saved.limit() == ranking.limit();
            case OriginalShape.Failure ignored -> false;
        };
        return matches
                ? new DecodingRestoration.Restored(
                        new PreparedDecoding(selected, shape, bindings.tools(), bindings.history()))
                : new DecodingRestoration.Refused(PreparationProblem.CALL_INVALID);
    }

    private boolean matchesHistory(List<Bytes> original) {
        var history = bindings.history();
        if (original.size() != history.size()) {
            return false;
        }
        for (int index = 0; index < original.size(); index++) {
            if (!original.get(index).equals(history.get(index).digest())) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String toString() {
        return "DecodingRestoreRequest";
    }
}
