package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Map;
import org.libprunus.ai.catalog.CacheClearControl;
import org.libprunus.ai.catalog.CacheProfile;
import org.libprunus.ai.catalog.CacheUse;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.RetentionBounds;
import org.libprunus.ai.catalog.RetentionMechanism;
import org.libprunus.ai.catalog.RouteCacheRestrictions;
import org.libprunus.ai.catalog.RouteConstraints;
import org.libprunus.ai.catalog.SearchCapabilities;
import org.libprunus.ai.catalog.VerifiedErasure;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.bytes.Bytes;

final class ProtocolRouteChecks {

    private ProtocolRouteChecks() {}

    static void preflight(ProtocolRegistration registration, ConstructionBounds bounds) {
        ModelRegistration model = registration.model();
        requireItemCount(model.processing().size(), "processing profiles", bounds.items(), ITEM_COUNT);
        requireItemCount(model.routes().size(), "operation routes", bounds.items(), ITEM_COUNT);
        model.routes().values().forEach(route -> {
            requireItemCount(route.cache().profiles().size(), "route cache profiles", bounds.items(), ITEM_COUNT);
            for (RetentionBounds retention : route.retention().mechanisms().values()) {
                requireItemCount(retention.erasures().size(), "registered erasures", bounds.items(), ITEM_COUNT);
            }
        });
        model.processing().forEach(profile -> {
            requireItemCount(profile.resources().limits().size(), "resource limits", bounds.items(), ITEM_COUNT);
            requireItemCount(
                    profile.resources().physical().size(), "physical resource constraints", bounds.items(), ITEM_COUNT);
        });
    }

    static void check(ProtocolRegistration supplied, ProtocolPlan compiled, ConstructionBounds bounds) {
        ModelRegistration model = supplied.model();
        ProtocolRegistration.Endpoint endpoint = supplied.endpoint();
        if (compiled.registration() != supplied) {
            throw DEFAULT.invalid(
                    RefusalRule.CONSTRAINT,
                    "compiled protocol plan",
                    "Compiled protocol plan differs from the registration");
        }
        model.routes().forEach((route, facts) -> {
            var allowed = model.operations().allowed().get(route.operation());
            if (allowed == null
                    || !allowed.contains(route.delivery())
                    || (route.delivery() == Delivery.BATCH) != facts.batch().isPresent()
                    || (route.operation() == Operation.EMBED)
                            != facts.embedding().isPresent()) {
                throw DEFAULT.invalid(
                        RefusalRule.CONSTRAINT,
                        "operation route",
                        "Operation route conflicts with registered capabilities");
            }
            RouteSupport support = compiled.routeSupport(route);
            requireItemCount(support.cache().profiles().size(), "compiled cache profiles", bounds.items(), ITEM_COUNT);
            checkSearch(model.search(), support);
            checkCache(facts.cache(), support.cache());
            checkRetention(route, facts, endpoint.destination());
            checkEncodedRequestBytes(facts);
            var batch = compiled.batchProtocol(route);
            if (route.delivery() == Delivery.BATCH
                    && !compiled.batchOperations().isEmpty()
                    && batch.isEmpty()) {
                throw DEFAULT.missing(RefusalRule.CONSTRAINT, "batch protocol");
            }
            batch.ifPresent(profile -> checkBatchProfile(route, compiled, profile));
        });
    }

    private static void checkBatchProfile(OperationRoute route, ProtocolPlan plan, BatchProtocol profile) {
        DEFAULT.requireCondition(
                route.delivery() == Delivery.BATCH
                        && route.operation() == Operation.GENERATE
                        && plan.batchOperations().containsAll(ProtocolPlan.BATCH_CREATION_OPERATIONS),
                "batch protocol",
                RefusalRule.CONSTRAINT,
                "Batch protocol requires a generation batch route with both file write operations");
        int maximumPages;
        try {
            maximumPages = profile.maximumLookupPages();
        } catch (RuntimeException failure) {
            throw DEFAULT.missing(RefusalRule.FAILED, "batch lookup page limit");
        }
        DEFAULT.requirePositive(maximumPages, "batch lookup page limit");
    }

    private static void checkSearch(SearchCapabilities declared, RouteSupport support) {
        var modes = declared.domains().keySet();
        if (!support.encodableSearchModes().containsAll(modes)) {
            throw DEFAULT.invalid(
                    RefusalRule.CONSTRAINT, "search modes", "Search modes must be encodable on the route");
        }
        if (declared.canForceSearch() && !support.forcedSearchModes().containsAll(modes)) {
            throw DEFAULT.invalid(
                    RefusalRule.CONSTRAINT,
                    "forced search modes",
                    "Forced search modes must be encodable on the route");
        }
    }

    static void checkProcessingCache(CacheProfile processing, RouteCacheRestrictions registered) {
        if (!processing.allowedUses().containsAll(registered.allowedUses())
                || registered.profiles().stream().anyMatch(profile -> !covers(processing, profile))) {
            throw DEFAULT.invalid(
                    RefusalRule.CONSTRAINT,
                    "route cache profile",
                    "Route cache profile exceeds its processing profile");
        }
    }

    private static void checkCache(RouteCacheRestrictions registered, RouteCacheRestrictions compiled) {
        if (registered.profiles().isEmpty()
                || registered.allowedUses().isEmpty()
                || !compiled.allowedUses().containsAll(registered.allowedUses())
                || registered.profiles().stream()
                        .anyMatch(profile ->
                                compiled.profiles().stream().noneMatch(supported -> covers(supported, profile)))) {
            throw DEFAULT.invalid(
                    RefusalRule.CONSTRAINT, "route cache support", "Route cache support must cover the registration");
        }
        for (CacheUse use : registered.allowedUses()) {
            if (registered.profiles().stream()
                    .noneMatch(profile -> profile.allowedUses().contains(use))) {
                throw DEFAULT.invalid(
                        RefusalRule.CONSTRAINT, "route cache use", "Route cache use requires an applicable profile");
            }
        }
    }

    private static boolean covers(CacheProfile supported, CacheProfile registered) {
        return supported.mechanism() == registered.mechanism()
                && supported.domain().equals(registered.domain())
                && supported.allowedUses().containsAll(registered.allowedUses())
                && supported.boundaries().containsAll(registered.boundaries())
                && supported.reuseControls().containsAll(registered.reuseControls())
                && supported.clearControls().containsAll(registered.clearControls());
    }

    private static void checkRetention(OperationRoute route, RouteConstraints facts, DestinationBinding destination) {
        Map<RetentionMechanism, RetentionBounds> retention = facts.retention().mechanisms();
        for (CacheProfile profile : facts.cache().profiles()) {
            switch (profile.mechanism()) {
                case AUTOMATIC, EXPLICIT -> requireRetention(retention, RetentionMechanism.PROMPT_CACHE);
                case SLOT_AFFINITY -> requireRetention(retention, RetentionMechanism.KV);
                case DISABLED_EXPLICIT -> {}
            }
            if (profile.clearControls().contains(CacheClearControl.CLEAR_KV)) {
                requireRetention(retention, RetentionMechanism.KV);
            }
        }
        if (facts.batch().isPresent()) {
            requireRetention(retention, RetentionMechanism.STORED_RESPONSE);
        }
        for (RetentionBounds bounds : retention.values()) {
            for (VerifiedErasure proof : bounds.erasures()) {
                if (!destination.equals(proof.destination()) || !route.equals(proof.route())) {
                    throw DEFAULT.invalid(
                            RefusalRule.CONSTRAINT,
                            "verified erasure",
                            "Verified erasure must match the route and destination");
                }
            }
        }
    }

    private static void requireRetention(
            Map<RetentionMechanism, RetentionBounds> retention, RetentionMechanism mechanism) {
        if (!retention.containsKey(mechanism)) {
            throw DEFAULT.invalid(
                    RefusalRule.CONSTRAINT, "route retention", "Route retention requires applicable mechanism facts");
        }
    }

    private static void checkEncodedRequestBytes(RouteConstraints facts) {
        if (facts.transport().encodedRequestBytes() > Bytes.MAXIMUM_SIZE) {
            throw DEFAULT.invalid(
                    RefusalRule.LIMIT_EXCEEDED,
                    "encoded request bytes",
                    "Encoded request bytes exceed writer capacity");
        }
    }
}
