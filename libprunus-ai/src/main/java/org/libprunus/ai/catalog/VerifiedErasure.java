package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireLength;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.bytes.Bytes;

public final class VerifiedErasure {

    private static final String EVIDENCE = "erasure evidence";
    private static final BoundRefusal EVIDENCE_LIMIT =
            BoundRefusal.withMessage(DEFAULT, RefusalRule.LIMIT_EXCEEDED, "Erasure evidence exceeds the byte limit");

    private final ErasureMethodId method;
    private final DestinationBinding destination;
    private final OperationRoute route;
    private final Bytes evidence;

    private VerifiedErasure(
            ErasureMethodId method, DestinationBinding destination, OperationRoute route, Bytes evidence) {
        this.method = method;
        this.destination = destination;
        this.route = route;
        this.evidence = evidence;
    }

    public static VerifiedErasure of(
            ErasureMethodId method,
            DestinationBinding destination,
            OperationRoute route,
            byte[] evidence,
            ConstructionBounds bounds) {
        requireBounds(bounds);
        require(method, "erasure method", DEFAULT);
        require(destination, "erasure destination", DEFAULT);
        require(route, "erasure route", DEFAULT);
        int ceiling = Math.min(bounds.erasureEvidenceBytes(), Bytes.MAXIMUM_SIZE);
        requireLength(require(evidence, EVIDENCE, DEFAULT).length, EVIDENCE, ceiling, EVIDENCE_LIMIT);
        return new VerifiedErasure(method, destination, route, Bytes.copyOf(evidence, ceiling));
    }

    public ErasureMethodId method() {
        return method;
    }

    public DestinationBinding destination() {
        return destination;
    }

    public OperationRoute route() {
        return route;
    }

    public Bytes evidence() {
        return evidence;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof VerifiedErasure value
                && method.equals(value.method)
                && destination.equals(value.destination)
                && route.equals(value.route)
                && evidence.equals(value.evidence);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * (31 * method.hashCode() + destination.hashCode()) + route.hashCode()) + evidence.hashCode();
    }
}
