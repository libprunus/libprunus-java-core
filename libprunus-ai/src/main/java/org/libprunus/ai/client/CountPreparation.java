package org.libprunus.ai.client;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.protocol.InputTokenCounting;
import org.libprunus.ai.protocol.SingleCallProjection;

final class CountPreparation {
    private CountPreparation() {}

    static InputTokenCountPreparation prepare(FrozenCall call, ConstructionBounds bounds) {
        InputTokenCountPreparation result;
        try {
            result = project(call, bounds);
        } catch (RuntimeException failure) {
            result = new InputTokenCountPreparation.Refused(PreparationProblem.TRANSPORT_UNREPRESENTABLE);
        }
        if (result instanceof InputTokenCountPreparation.Refused refused) {
            CallPreparation.recordRefusal(refused.problem());
        }
        return result;
    }

    private static InputTokenCountPreparation project(FrozenCall call, ConstructionBounds bounds) {
        var projection = call.input.plan().projection(call.decoding().route());
        if (!(projection instanceof InputTokenCounting counting)) {
            return new InputTokenCountPreparation.Refused(PreparationProblem.CAPABILITY_UNSUPPORTED);
        }
        return switch (counting.projectCount(call.encoding)) {
            case SingleCallProjection.Encoding.TooLarge ignored ->
                new InputTokenCountPreparation.Refused(PreparationProblem.REQUEST_TOO_LARGE);
            case SingleCallProjection.Encoding.Unsupported ignored ->
                new InputTokenCountPreparation.Refused(PreparationProblem.TRANSPORT_UNREPRESENTABLE);
            case SingleCallProjection.Encoding.Encoded encoded -> {
                var request = encoded.request();
                if (request.body().size() > call.maximumBytes) {
                    yield new InputTokenCountPreparation.Refused(PreparationProblem.REQUEST_TOO_LARGE);
                }
                request.requireTransportHeaders(bounds);
                yield new InputTokenCountPreparation.Prepared(request, counting::openCountReader);
            }
        };
    }
}
