package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.io.Serial;
import java.util.HashSet;
import org.libprunus.ai.admission.SlotReading;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class TransportAssembly {
    private TransportAssembly() {}

    public static long validate(TransportConfiguration configuration) {
        var destinations = new HashSet<DestinationBinding>();
        for (var endpoint : configuration.endpoints()) {
            if (!destinations.add(endpoint.registration().destination())) {
                throw refused(RefusalRule.DUPLICATE, "transport endpoint", "Duplicate transport endpoint");
            }
            if (endpoint.slotRegistration().isPresent()) {
                var exclusive = endpoint.slotRegistration().orElseThrow().exclusiveLimits();
                var coordinator = configuration.slotCoordinator();
                if (exclusive.isEmpty()
                        || coordinator.isEmpty()
                        || exclusive.keySet().stream()
                                .anyMatch(slot ->
                                        coordinator.orElseThrow().held(slot) instanceof SlotReading.Unavailable)) {
                    throw refused(
                            RefusalRule.REGISTRATION,
                            "exclusive endpoint",
                            "Exclusive endpoint requires verified registration");
                }
            }
        }
        long threshold = configuration.largeResponsePermits().thresholdBytes();
        if (threshold <= 0) {
            throw refused(
                    RefusalRule.POSITIVE, "large response threshold", "Large response threshold must be positive");
        }
        return threshold;
    }

    public static IllegalArgumentException failure(RuntimeException cause) {
        return cause instanceof Rejected rejected
                ? rejected
                : DEFAULT.invalid(RefusalRule.FAILED, "http transport assembly", "HTTP transport assembly failed");
    }

    private static Rejected refused(RefusalRule rule, String subject, String message) {
        return DEFAULT.refused(rule, subject, new Rejected(message));
    }

    public static void closeInputs(TransportConfiguration configuration) {
        release("transport scheduler", configuration.scheduler()::shutdown);
    }

    public static void closeClient(Runnable close) {
        release("http client", close);
    }

    private static void release(String subject, Runnable operation) {
        try {
            operation.run();
        } catch (RuntimeException failure) {
            RuleRefusal.record(RefusalRule.RELEASE_DELIVERY_FAILED, subject);
        }
    }

    private static final class Rejected extends IllegalArgumentException {
        @Serial
        private static final long serialVersionUID = 1L;

        private Rejected(String message) {
            super(message);
        }
    }
}
