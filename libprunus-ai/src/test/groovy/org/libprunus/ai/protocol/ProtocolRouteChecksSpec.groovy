package org.libprunus.ai.protocol

import static org.libprunus.ai.catalog.fixture.CatalogTestData.*
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.*
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.time.Duration
import org.libprunus.ai.catalog.*
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.*
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.search.SearchMode
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ProtocolRouteChecksSpec extends Specification {
    private static final ConstructionBounds BOUNDS = ConstructionBounds.PROFILE
    private static final Set<SearchMode> ACTIVE_SEARCH_MODES = Set.of(SearchMode.OFFLINE, SearchMode.NETWORK)
    private static final ProtocolId OTHER = new ProtocolId('unselected-fixture')

    def "accepts a declared force-search option when each route can force both declared modes"() {
        given:
        def supplied = registered(model: model(search: searchCapabilities(ACTIVE_SEARCH_MODES, true)))
        def modeSupport = [encodableSearchModes: ACTIVE_SEARCH_MODES, forcedSearchModes: ACTIVE_SEARCH_MODES]
        def selected = provider([PROTOCOL]) { plan(it, [routeSupports: [(SINGLE): modeSupport, (BATCH): modeSupport]]) }

        when:
        def compiled = ProtocolCompiler.compile([selected], [supplied], BOUNDS).plans().first()

        then:
        verifyAll {
            compiled.model().search().canForceSearch()
            compiled.model().search().domains().keySet() == ACTIVE_SEARCH_MODES
            [SINGLE, BATCH].every { compiled.routeSupport(it).encodableSearchModes() == ACTIVE_SEARCH_MODES }
            [SINGLE, BATCH].every { compiled.routeSupport(it).forcedSearchModes() == ACTIVE_SEARCH_MODES }
        }
    }

    def "refuses a force-search declaration when the #route route supports #missing only on demand"(
        OperationRoute route, SearchMode missing) {
        given:
        def supplied = registered(model: model(search: searchCapabilities(ACTIVE_SEARCH_MODES, true)))
        def options = [SINGLE, BATCH].collectEntries { candidate ->
            [(candidate): [encodableSearchModes: ACTIVE_SEARCH_MODES,
                forcedSearchModes: candidate == route ? ACTIVE_SEARCH_MODES - missing : ACTIVE_SEARCH_MODES]]
        }
        def selected = provider([PROTOCOL]) { plan(it, [routeSupports: options]) }


        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], BOUNDS)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Forced search modes must be encodable on the route'
            selected.compiled.collect { it.model().identity() } == [supplied.model().identity()]
        }
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'forced search modes')

        cleanup:
        log?.close()

        where:
        route  | missing
        SINGLE | SearchMode.OFFLINE
        BATCH  | SearchMode.NETWORK
    }

    def "keeps an undeclared force-search option disabled on force-capable routes"() {
        given:
        def modes = Set.of(SearchMode.NETWORK)
        def supplied = registered(model: model(search: searchCapabilities(modes, false)))
        def forceSupport = [forcedSearchModes: modes]
        def selected = provider([PROTOCOL]) { plan(it, [routeSupports: [(SINGLE): forceSupport, (BATCH): forceSupport]]) }

        when:
        def compiled = ProtocolCompiler.compile([selected], [supplied], BOUNDS).plans().first()

        then:
        verifyAll {
            !compiled.model().search().canForceSearch()
            [SINGLE, BATCH].every { compiled.routeSupport(it).forcedSearchModes() == modes }
            compiled.model().search().domains().keySet() == modes
        }
    }

    def "refuses #missing declared for on-demand search when the #route route cannot encode it"(
        OperationRoute route, SearchMode missing) {
        given:
        def supplied = registered(model: model(search: searchCapabilities(ACTIVE_SEARCH_MODES, false)))
        def options = [SINGLE, BATCH].collectEntries { candidate ->
            [(candidate): [encodableSearchModes: candidate == route ? ACTIVE_SEARCH_MODES - missing : ACTIVE_SEARCH_MODES]]
        }
        def selected = provider([PROTOCOL]) { plan(it, [routeSupports: options]) }


        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], BOUNDS)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Search modes must be encodable on the route'
            selected.compiled.collect { it.model().identity() } == [supplied.model().identity()]
        }
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'search modes')

        cleanup:
        log?.close()

        where:
        route  | missing
        SINGLE | SearchMode.OFFLINE
        SINGLE | SearchMode.NETWORK
        BATCH  | SearchMode.OFFLINE
        BATCH  | SearchMode.NETWORK
    }

    def "compiles exact route-bound erasure and preserves the narrowed registered endpoint"() {
        given:
        def endpoint = registeredEndpoint()
        def proof = verifiedErasure(destination: endpoint.destination(), route: SINGLE, evidence: utf8('fixture-erasure'))
        def supplied = registered(model: modelWithErasure([proof] as Set), endpoint: endpoint)
        def selected = provider()

        when:
        def compiled = ProtocolCompiler.compile([selected], [supplied], BOUNDS).plans().first()

        then:
        verifyAll {
            selected.compiled.collect { it.model().identity() } == [supplied.model().identity()]
            compiled.endpoint().destination() == endpoint.destination()
            compiled.endpoint().origin() == endpoint.origin()
            compiled.endpoint().cacheDomain() == endpoint.cacheDomain()
            compiled.endpoint().isolation() == endpoint.isolation()
            compiled.model().routes().get(SINGLE).retention().mechanisms().get(RetentionMechanism.PROMPT_CACHE).erasures() == Set.of(proof)
        }
    }

    private enum ErasureBinding {
        ENDPOINT, RECEIVER, ACCOUNT, ROUTE

        @Override
        String toString() { name().toLowerCase(Locale.ROOT).replace('_', ' ') }
    }

    def "refuses erasure borrowed from a different #binding"(ErasureBinding binding) {
        given:
        def endpoint = registeredEndpoint()
        def destination = endpoint.destination()
        def borrowed = proofBinding(destination, binding)
        def proof = verifiedErasure(destination: borrowed.destination, route: borrowed.route, evidence: utf8('fixture-erasure'))
        def supplied = registered(model: modelWithErasure([proof] as Set), endpoint: endpoint)
        def selected = provider()


        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], BOUNDS)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Verified erasure must match the route and destination'
        verifyAll {
            selected.compiled.collect { it.model().identity() } == [supplied.model().identity()]
        }
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'verified erasure')

        cleanup:
        log?.close()

        where:
        binding << ErasureBinding.values()
    }

    def "combines route limits with only the selected invocation and preserves each applicable kind and unit"(ResourceKind kind, ResourceUnit unit) {
        given:
        def routeScope = new CapabilityScope(SINGLE, Optional.empty())
        def selectedScope = new CapabilityScope(SINGLE, Optional.of(InvocationKind.INITIAL))
        def siblingScope = new CapabilityScope(SINGLE, Optional.of(InvocationKind.CONTINUATION))
        def original = model()
        def general = resourceLimit(scope: routeScope, kind: ResourceKind.INPUT, unit: ResourceUnit.TOKENS, maximum: 30L)
        def selected = resourceLimit(scope: selectedScope, kind: kind, unit: unit, maximum: 42L)
        def sibling = resourceLimit(scope: siblingScope, kind: kind, unit: unit, maximum: 85L)
        def physical = new PhysicalResourceConstraint(routeScope, org.libprunus.ai.routing.fixture.RoutingTestData.topologyBuilder().build())
        def single = processingBuilder(SINGLE, 1)
            .resources(ResourceConstraints.builder().limits([general, selected, sibling]).physical([physical]).build())
            .build()
        def supplied = registered(model: model(processing: [single, original.processing().find { it.id() == BATCH.processing() }]))

        when:
        def compiled = ProtocolCompiler.compile([provider()], [supplied], BOUNDS).plans().first()

        then:
        verifyAll {
            compiled.limits(routeScope) == [general]
            compiled.limits(selectedScope).toSet() == [general, selected] as Set
            compiled.limits(siblingScope).toSet() == [general, sibling] as Set
            compiled.limits(new CapabilityScope(BATCH, Optional.empty())) == [resourceLimit(
                kind: ResourceKind.INPUT, maximum: 2_000L, unit: ResourceUnit.BYTES, scope: new CapabilityScope(BATCH, Optional.empty()))]
            compiled.model().processing().find { it.id() == SINGLE.processing() }.resources().physical() == [physical]
        }

        where:
        kind | unit
        ResourceKind.INPUT          | ResourceUnit.CODE_POINTS
        ResourceKind.OUTPUT         | ResourceUnit.TOKENS
        ResourceKind.REQUEST        | ResourceUnit.BYTES
        ResourceKind.SHARED_WINDOW  | ResourceUnit.TOKENS
    }

    def "derives per-route cache intents and retains explicit disable separately from verified clear"() {
        given:
        def original = model()
        def initial = original.routes().get(SINGLE)
        def explicit = cacheProfileBuilder(false, 'single-cache').mechanism(CacheMechanism.EXPLICIT)
            .allowedUses(Set.of(CacheUse.REUSE, CacheUse.DISABLED)).reuseControls(Set.of(CacheReuseControl.EXPLICIT_MARKER))
            .clearControls(Set.of(CacheClearControl.VERIFIED_ERASURE)).build()
        def allowed = new RouteCacheRestrictions(Set.of(CacheUse.REUSE), Set.of(explicit))
        def profiles = [processingBuilder(SINGLE, 1).cache(explicit).build(), processing(BATCH, 1)]
        def proof = verifiedErasure(destination: registeredEndpoint().destination())
        def retention = retentionPolicyBuilder([(RetentionMechanism.PROMPT_CACHE):
            retentionBuilder(Duration.ZERO, Duration.ofMinutes(1), Set.of(proof)).build()]).build()
        def route = RouteConstraints.builder().retention(retention).transport(initial.transport()).cache(allowed).build()
        def supplied = registered(model: model(processing: profiles, routes: original.routes() + [(SINGLE): route]))
        def broader = new RouteCacheRestrictions(Set.of(CacheUse.REUSE, CacheUse.DISABLED), Set.of(explicit))
        def selected = provider([PROTOCOL]) { plan(it, [routeSupports: [(SINGLE): [cache: broader]]]) }

        when:
        def compiled = ProtocolCompiler.compile([selected], [supplied], BOUNDS).plans().first()

        then:
        def routes = compiled.model().routes()
        verifyAll {
            routes.get(SINGLE).cache() == allowed
            routes.get(SINGLE).cache().profiles().first().clearControls() == Set.of(CacheClearControl.VERIFIED_ERASURE)
            routes.get(BATCH).cache() == new RouteCacheRestrictions(Set.of(CacheUse.DISABLED),
                Set.of(cacheProfile(true, 'batch-cache')))
            routes.get(BATCH).cache().profiles().first().clearControls() == Set.of(CacheClearControl.DISABLE_EXPLICIT)
        }
    }

    private enum CacheContract { ORIGINAL, OTHER_MECHANISM, NO_DECLARED_USE, NO_PROFILE_USE, NO_BOUNDARY, NO_REUSE, NO_CLEAR }

    def 'a compiled adapter must implement every declared cache capability before making a route available'() {
        given:
        def original = model()
        def facts = original.routes().get(SINGLE)
        def guaranteed = cacheProfileBuilder(false, 'single-cache').mechanism(CacheMechanism.EXPLICIT)
            .reuseControls(Set.of(CacheReuseControl.EXPLICIT_MARKER))
            .clearControls(Set.of(CacheClearControl.VERIFIED_ERASURE)).build()
        def scope = new RouteCacheRestrictions(Set.of(CacheUse.REUSE), Set.of(guaranteed))
        def selectedRoute = RouteConstraints.builder().retention(facts.retention()).cache(scope).transport(facts.transport()).build()
        def singleProfile = processingBuilder(SINGLE, 1).cache(guaranteed).build()
        def supplied = registered(model: model(processing: [singleProfile, processing(BATCH, 1)],
            routes: original.routes() + [(SINGLE): selectedRoute]))
        def available = cacheProfileBuilder(false, 'single-cache')
            .mechanism(capability == CacheContract.OTHER_MECHANISM ? CacheMechanism.AUTOMATIC : guaranteed.mechanism())
            .allowedUses(capability == CacheContract.NO_PROFILE_USE ? Set.of(CacheUse.DISABLED) : guaranteed.allowedUses())
            .boundaries(capability == CacheContract.NO_BOUNDARY ? Set.of() : guaranteed.boundaries())
            .reuseControls(capability == CacheContract.NO_REUSE ? Set.of() : guaranteed.reuseControls())
            .clearControls(capability == CacheContract.NO_CLEAR ? Set.of() : guaranteed.clearControls()).build()
        def support = new RouteCacheRestrictions(capability == CacheContract.NO_DECLARED_USE ? Set.of() : scope.allowedUses(), Set.of(available))
        def adapter = provider([PROTOCOL]) { plan(it, [routeSupports: [(SINGLE): [cache: support]]]) }
        def log = new RefusalLogCapture()
        def decision = null
        def refusal = null

        when:
        try {
            decision = ProtocolCompiler.compile([adapter], [supplied], BOUNDS)
        } catch (IllegalArgumentException failure) {
            refusal = failure
        }

        then:
        if (capability == CacheContract.ORIGINAL) {
            assert decision.plans().size() == 1
            assert decision.plans().first().model().routes().get(SINGLE).cache() == scope
            assert refusal == null
        } else {
            assert decision == null
            assert refusal.message == 'Route cache support must cover the registration'
            log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'route cache support')
        }

        cleanup:
        log?.close()

        where:
        capability << CacheContract.values()
    }

    private enum RouteProblem {
        WRITER_CAPACITY_EXCEEDED, MISSING_ROUTE_SUPPORT, INCOMPATIBLE_CACHE_PROFILE

        @Override
        String toString() { name().toLowerCase(Locale.ROOT).replace('_', ' ') }
    }

    def "refuses #problem in compiled route facts"(RouteProblem problem, long encodedBytes, String message, RefusalRule rule, String subject) {
        given:
        def original = model()
        def originalRoute = original.routes().get(SINGLE)
        def transport = new TransportLimits(encodedBytes, originalRoute.transport().reception())
        def single = RouteConstraints.builder().retention(originalRoute.retention()).transport(transport).cache(originalRoute.cache()).build()
        def supplied = registered(model: model(routes: original.routes() + [(SINGLE): single]))
        def incompatible = new RouteCacheRestrictions(Set.of(CacheUse.REUSE), Set.of(cacheProfile(false, 'other-cache')))
        def selected = provider([PROTOCOL]) {
            def options = switch (problem) {
                case RouteProblem.WRITER_CAPACITY_EXCEEDED -> [omitSupport: null, routeSupports: [:]]
                case RouteProblem.MISSING_ROUTE_SUPPORT -> [omitSupport: SINGLE, routeSupports: [:]]
                case RouteProblem.INCOMPATIBLE_CACHE_PROFILE -> [omitSupport: null, routeSupports: [(SINGLE): [cache: incompatible]]]
            }
            plan(it, options)
        }


        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], BOUNDS)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == message
            selected.compiled.collect { it.model().identity() } == [supplied.model().identity()]
        }
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        problem                                 | encodedBytes            || message                                              | rule                       | subject
        RouteProblem.WRITER_CAPACITY_EXCEEDED   | Bytes.MAXIMUM_SIZE + 1L || 'Encoded request bytes exceed writer capacity'         | RefusalRule.LIMIT_EXCEEDED | 'encoded request bytes'
        RouteProblem.MISSING_ROUTE_SUPPORT      | 8_192L                  || 'Route support is required'                           | RefusalRule.REQUIRED       | 'route support'
        RouteProblem.INCOMPATIBLE_CACHE_PROFILE | 8_192L                  || 'Route cache support must cover the registration'     | RefusalRule.CONSTRAINT     | 'route cache support'
    }

    def "refuses missing applicable prompt-cache retention on a route with a populated sibling"() {
        given:
        def original = model()
        def single = original.routes().get(SINGLE)
        def batch = original.routes().get(BATCH)
        def retained = batch.retention().mechanisms()
        def promptCache = single.retention().mechanisms().get(RetentionMechanism.PROMPT_CACHE)
        def missing = RouteConstraints.builder().transport(single.transport()).cache(single.cache())
            .retention(retentionPolicyBuilder(retained).build()).build()
        def sibling = RouteConstraints.builder().transport(batch.transport()).cache(batch.cache()).batch(batch.batch().orElseThrow())
            .retention(retentionPolicyBuilder(retained + [(RetentionMechanism.PROMPT_CACHE): promptCache]).build()).build()
        def supplied = registered(model: model(routes: [(SINGLE): missing, (BATCH): sibling]))


        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([provider()], [supplied], BOUNDS)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Route retention requires applicable mechanism facts'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'route retention')

        cleanup:
        log?.close()

    }

    def "refuses missing #mechanism retention when the registered route uses #trigger"(
        OperationRoute route, CacheMechanism cacheMechanism, CacheReuseControl reuse,
        Set<CacheClearControl> clear, RetentionMechanism mechanism, String trigger) {
        given:
        def original = model()
        def profile = cacheProfileBuilder(route == BATCH, 'route-retention-cache')
            .mechanism(cacheMechanism).reuseControls(reuse == null ? Set.of() : Set.of(reuse))
            .clearControls(clear).build()
        def processingProfile = processingBuilder(route, 1).cache(profile).build()
        def alternative = mechanism == RetentionMechanism.KV ? RetentionMechanism.PROMPT_CACHE : RetentionMechanism.KV
        def retention = retentionPolicyBuilder([(alternative): retentionBuilder().build()]).build()
        def changed = constraintsBuilder(route, processingProfile, 1).retention(retention).build()
        def sibling = route == SINGLE ? BATCH : SINGLE
        def supplied = registered(model: model(processing: [processingProfile, processing(sibling, 1)],
            routes: original.routes() + [(route): changed]))
        def selected = provider()


        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], BOUNDS)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Route retention requires applicable mechanism facts'
            selected.compiled.collect { it.model().identity() } == [supplied.model().identity()]
        }
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'route retention')

        cleanup:
        log?.close()

        where:
        route  | cacheMechanism                   | reuse                          | clear                                  | mechanism                          | trigger
        SINGLE | CacheMechanism.SLOT_AFFINITY     | CacheReuseControl.SLOT_AFFINITY | Set.of()                               | RetentionMechanism.KV              | 'slot affinity'
        SINGLE | CacheMechanism.AUTOMATIC         | CacheReuseControl.AUTOMATIC     | Set.of(CacheClearControl.CLEAR_KV)     | RetentionMechanism.KV              | 'an explicit KV clear control'
        BATCH  | CacheMechanism.DISABLED_EXPLICIT | null                            | Set.of(CacheClearControl.DISABLE_EXPLICIT) | RetentionMechanism.STORED_RESPONSE | 'a batch result window'
    }

    def "refuses a compiled route whose delivery is absent from the operation capability"() {
        given:
        def supplied = registered(model: model(deliveries: Set.of(Delivery.BATCH)))
        def selected = provider()


        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], BOUNDS)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Operation route conflicts with registered capabilities'
            selected.compiled.collect { it.model().identity() } == [supplied.model().identity()]
        }
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'operation route')

        cleanup:
        log?.close()

    }

    private enum CacheFact {
        INTENT, CACHE_DOMAIN

        @Override
        String toString() { name().toLowerCase(Locale.ROOT).replace('_', ' ') }
    }

    def "refuses a route #fact outside its processing cache profile"(CacheFact fact) {
        given:
        def original = model()
        def single = original.routes().get(SINGLE)
        def cache = single.cache()
        def declared = switch (fact) {
            case CacheFact.INTENT -> new RouteCacheRestrictions(Set.of(CacheUse.DISABLED), cache.profiles())
            case CacheFact.CACHE_DOMAIN -> new RouteCacheRestrictions(cache.allowedUses(), Set.of(cacheProfile(false, 'other-cache')))
        }
        def route = RouteConstraints.builder().retention(single.retention()).transport(single.transport()).cache(declared).build()
        def supplied = registered(model: model(routes: original.routes() + [(SINGLE): route]))

        def log = new RefusalLogCapture()

        when:
        plan(supplied)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Route cache profile exceeds its processing profile'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'route cache profile')

        cleanup:
        log?.close()

        where:
        fact << CacheFact.values()
    }

    def "refuses a compiled #mismatch that differs from the original registration"(EndpointFact mismatch) {
        given:
        def supplied = registered()
        def changes = switch (mismatch) {
            case EndpointFact.REGISTRATION -> [model: supplied.model()]
            case EndpointFact.PROTOCOL -> [model: model(protocol: OTHER)]
            case EndpointFact.MODEL -> [model: model(identity: identity('kite', 'other'))]
            case EndpointFact.DESTINATION -> [endpoint: registeredEndpoint(destination: destination('different-account'))]
            case EndpointFact.ORIGIN -> [endpoint: registeredEndpoint(origin: URI.create('https://other.example.org'))]
            case EndpointFact.CACHE_DOMAIN -> [endpoint: registeredEndpoint(cacheDomain: new CacheDomain('other-cache'))]
            case EndpointFact.ISOLATION -> [endpoint: registeredEndpoint(isolation: org.libprunus.ai.routing.CacheIsolation.VERIFIED_PRIVATE)]
        }
        def changed = registered(changes)
        def selected = provider([PROTOCOL]) { plan(changed) }


        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], BOUNDS)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Compiled protocol plan differs from the registration'
        verifyAll {
            selected.compiled.collect { it.model().identity() } == [supplied.model().identity()]
        }
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'compiled protocol plan')

        cleanup:
        log?.close()

        where:
        mismatch << EndpointFact.values()
    }

    private enum EndpointFact {
        REGISTRATION, PROTOCOL, MODEL, DESTINATION, ORIGIN, CACHE_DOMAIN, ISOLATION
    }

    private static Map proofBinding(DestinationBinding original, ErasureBinding changed) {
        return switch (changed) {
            case ErasureBinding.ENDPOINT -> [destination: new DestinationBinding(
                new EndpointId('elsewhere'), original.receiver(), original.account()), route: SINGLE]
            case ErasureBinding.RECEIVER -> [destination: new DestinationBinding(
                original.endpoint(), new ReceiverId('elsewhere'), original.account()), route: SINGLE]
            case ErasureBinding.ACCOUNT -> [destination: new DestinationBinding(
                original.endpoint(), original.receiver(), new AccountId('elsewhere')), route: SINGLE]
            case ErasureBinding.ROUTE -> [destination: new DestinationBinding(
                original.endpoint(), original.receiver(), original.account()), route: BATCH]
        }
    }

    private enum CacheRestriction {
        EMPTY_PROFILES, EMPTY_INTENTS, UNCOVERED_INTENT

        @Override
        String toString() { name().toLowerCase(Locale.ROOT).replace('_', ' ') }
    }

    def "refuses #scenario in the registered cache restrictions"(CacheRestriction scenario, String subject, String message) {
        given:
        def original = model()
        def originalRoute = original.routes().get(SINGLE)
        def restrictions = switch (scenario) {
            case CacheRestriction.EMPTY_PROFILES -> [
                allowed: Set.of(CacheUse.REUSE), profiles: Set.of(), processingUses: Set.of(CacheUse.REUSE)]
            case CacheRestriction.EMPTY_INTENTS -> [
                allowed: Set.of(), profiles: originalRoute.cache().profiles(), processingUses: Set.of(CacheUse.REUSE)]
            case CacheRestriction.UNCOVERED_INTENT -> {
                def allowed = Set.of(CacheUse.REUSE, CacheUse.DISABLED)
                yield [allowed: allowed, profiles: originalRoute.cache().profiles(), processingUses: allowed]
            }
        }
        def processingCache = cacheProfileBuilder(false, 'single-cache')
            .allowedUses(restrictions.processingUses).build()
        def single = processingBuilder(SINGLE, 1).cache(processingCache).build()
        def changed = RouteConstraints.builder().retention(originalRoute.retention()).transport(originalRoute.transport())
            .cache(new RouteCacheRestrictions(restrictions.allowed, restrictions.profiles)).build()
        def supplied = registered(model: model(processing: [single, processing(BATCH, 1)], routes: original.routes() + [(SINGLE): changed]))
        def selected = provider()
        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], BOUNDS)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), subject)
        selected.compiled.collect { it.model().identity() } == [supplied.model().identity()]

        cleanup:
        log?.close()

        where:
        scenario                          || subject               | message
        CacheRestriction.EMPTY_PROFILES   || 'route cache support' | 'Route cache support must cover the registration'
        CacheRestriction.EMPTY_INTENTS    || 'route cache support' | 'Route cache support must cover the registration'
        CacheRestriction.UNCOVERED_INTENT || 'route cache use'     | 'Route cache use requires an applicable profile'
    }

}
