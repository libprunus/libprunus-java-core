package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.libprunus.ai.catalog.ToolNameLimits;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;

public final class ProtocolCompiler {

    private ProtocolCompiler() {}

    public static CompiledProtocols compile(
            List<ProtocolProvider> providers, List<ProtocolRegistration> registrations, ConstructionBounds bounds) {
        requireBounds(bounds);
        requireItemCount(
                require(providers, "providers", DEFAULT, PLURAL).size(), "providers", bounds.items(), ITEM_COUNT);
        requireItemCount(
                require(registrations, "registrations", DEFAULT, PLURAL).size(),
                "registrations",
                bounds.items(),
                ITEM_COUNT);
        Map<ProtocolId, ProtocolProvider> indexed = indexProviders(providers, bounds);
        List<ProtocolRegistration> checked = preflight(registrations, indexed, bounds);
        List<ProtocolPlan> plans = new ArrayList<>(checked.size());
        ToolNameLimits.Builder namingLimits = ToolNameLimits.builder(bounds);
        for (ProtocolRegistration registration : checked) {
            ProtocolProvider provider =
                    require(indexed.get(registration.model().protocol()), "protocol provider", DEFAULT);
            ProtocolPlan plan = compile(provider, registration);
            ProtocolRouteChecks.check(registration, plan, bounds);
            namingLimits.add(registration.model().namingRule(), plan.toolNameLimit());
            plans.add(plan);
        }
        return new CompiledProtocols(plans, namingLimits.build());
    }

    private static Map<ProtocolId, ProtocolProvider> indexProviders(
            List<ProtocolProvider> providers, ConstructionBounds bounds) {
        Map<ProtocolId, ProtocolProvider> indexed = new HashMap<>();
        for (Object value : providers) {
            if (!(value instanceof ProtocolProvider provider)) {
                throw DEFAULT.invalid(RefusalRule.CONSTRAINT, "providers", "Providers must implement the protocol SPI");
            }
            List<ProtocolId> identifiers;
            try {
                identifiers = provider.protocols();
            } catch (RuntimeException failure) {
                throw compilationFailed();
            }
            String subject = "protocol identifiers";
            requireItemCount(
                    require(identifiers, subject, DEFAULT).size(),
                    subject,
                    bounds.items() - indexed.size(),
                    ITEM_COUNT);
            for (Object entry : identifiers) {
                if (!(entry instanceof ProtocolId identifier)) {
                    throw DEFAULT.invalid(RefusalRule.CONSTRAINT, subject, "Protocol identifiers must be typed");
                }
                if (indexed.putIfAbsent(identifier, provider) != null) {
                    throw DEFAULT.invalid(RefusalRule.DUPLICATE, subject, "Protocol identifiers must be unique");
                }
            }
        }
        return indexed;
    }

    private static List<ProtocolRegistration> preflight(
            List<ProtocolRegistration> registrations,
            Map<ProtocolId, ProtocolProvider> indexed,
            ConstructionBounds bounds) {
        List<ProtocolRegistration> checked = new ArrayList<>(registrations.size());
        for (Object value : registrations) {
            if (!(value instanceof ProtocolRegistration registration)) {
                throw DEFAULT.invalid(RefusalRule.CONSTRAINT, "registrations", "Registrations must be typed");
            }
            if (!indexed.containsKey(registration.model().protocol())) {
                throw DEFAULT.invalid(
                        RefusalRule.CONSTRAINT, "protocol identifier", "Protocol identifier is unsupported");
            }
            ProtocolRouteChecks.preflight(registration, bounds);
            checked.add(registration);
        }
        return checked;
    }

    private static ProtocolPlan compile(ProtocolProvider provider, ProtocolRegistration registration) {
        ProtocolPlan plan;
        try {
            plan = provider.compile(registration);
        } catch (ProtocolProvider.ConfigurationRefusal refused) {
            throw refused;
        } catch (RuntimeException failure) {
            throw compilationFailed();
        }
        return require(plan, "compiled protocol plan", DEFAULT);
    }

    private static IllegalArgumentException compilationFailed() {
        DEFAULT.logRefusal(RefusalRule.FAILED, "protocol compilation");
        return new ProtocolProvider.ConfigurationRefusal(ProtocolProvider.ConfigurationRefusal.Reason.PROTOCOL);
    }

    public static final class CompiledProtocols {

        private final List<ProtocolPlan> plans;
        private final ToolNameLimits namingLimits;

        private CompiledProtocols(List<ProtocolPlan> plans, ToolNameLimits namingLimits) {
            this.plans = List.copyOf(plans);
            this.namingLimits = namingLimits;
        }

        public List<ProtocolPlan> plans() {
            return plans;
        }

        @NotApi
        public ToolNameLimits namingLimits() {
            return namingLimits;
        }
    }
}
