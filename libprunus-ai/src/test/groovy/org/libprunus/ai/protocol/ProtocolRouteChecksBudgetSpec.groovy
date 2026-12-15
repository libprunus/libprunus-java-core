package org.libprunus.ai.protocol

import static org.libprunus.ai.catalog.fixture.CatalogTestData.*
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.*
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyBuilder

import java.time.Duration
import org.libprunus.ai.catalog.*
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.*
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonLimits
import spock.lang.Specification

class ProtocolRouteChecksBudgetSpec extends Specification {
    private static final ConstructionBounds BOUNDS = ConstructionBounds.PROFILE

    def "registers a route without any context limit and publishes no context window"() {
        given:
        def requestBytes = resourceLimit(kind: ResourceKind.REQUEST, maximum: 8_192L, unit: ResourceUnit.BYTES)
        def single = processingBuilder(SINGLE, 1)
            .resources(ResourceConstraints.builder().limits([requestBytes]).physical([]).build()).build()
        def batch = processingBuilder(BATCH, 1)
            .resources(ResourceConstraints.builder().limits([]).physical([]).build()).build()
        def supplied = registered(model: model(processing: [single, batch]))

        when:
        def compiled = ProtocolCompiler.compile([provider()], [supplied], BOUNDS).plans().first()
        def published = compiled.model().processing().collectMany { it.resources().limits() }

        then:
        verifyAll {
            compiled.limits(new CapabilityScope(SINGLE, Optional.empty())) == [requestBytes]
            published == [requestBytes]
            published.every { it.kind() != ResourceKind.INPUT && it.kind() != ResourceKind.SHARED_WINDOW }
        }
    }

    def "accepts a generation route with a context budget for every invocation and no route-wide context budget"() {
        given:
        def scoped = InvocationKind.values().toList().withIndex().collect { invocation, index ->
            resourceLimit(kind: ResourceKind.SHARED_WINDOW, maximum: 100L + index, unit: ResourceUnit.TOKENS,
                scope: new CapabilityScope(SINGLE, Optional.of(invocation)))
        }
        def resources = ResourceConstraints.builder().limits(scoped).physical([]).build()
        def single = processingBuilder(SINGLE, 1).resources(resources).build()
        def supplied = registered(model: model(processing: [single, processing(BATCH, 1)]))

        when:
        def compiled = ProtocolCompiler.compile([provider()], [supplied], BOUNDS).plans().first()

        then:
        verifyAll {
            compiled.limits(new CapabilityScope(SINGLE, Optional.empty())).isEmpty()
            scoped.every { compiled.limits(it.scope()) == [it] }
        }
    }

    def "accepts #encodedBytes of encoded request independently of JSON code-point and reception limits"() {
        given:
        def original = model()
        def baseline = original.routes().get(SINGLE)
        def transport = new TransportLimits(encodedBytes, baseline.transport().reception())
        def route = RouteConstraints.builder().retention(baseline.retention()).transport(transport).cache(baseline.cache()).build()
        def supplied = registered(model: model(routes: original.routes() + [(SINGLE): route]))

        when:
        def compiled = ProtocolCompiler.compile([provider()], [supplied], BOUNDS).plans().first()

        then:
        verifyAll {
            compiled.model().routes().get(SINGLE).transport().encodedRequestBytes() == encodedBytes
            compiled.model().routes().get(SINGLE).transport().reception().recordBytes() == 4_096
            compiled.limits(new CapabilityScope(SINGLE, Optional.empty())).collect { [it.maximum(), it.unit()] } ==
                [[1_000L, ResourceUnit.TOKENS]]
        }

        where:
        encodedBytes << [JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS, JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS + 1L, (long) Bytes.MAXIMUM_SIZE]
    }

    def "compiled cache profile budget accepts its exact count and refuses the next compiled profile"() {
        given:
        def supplied = registered()
        def profiles = (0..<profileCount).collect { index ->
            cacheProfile(false, index == 0 ? 'single-cache' : 'additional-cache-' + index)
        } as Set
        def cache = new RouteCacheRestrictions(Set.of(CacheUse.REUSE), profiles)
        def selected = provider([PROTOCOL]) { plan(it, [routeSupports: [(SINGLE): [cache: cache]]]) }
        def log = new RefusalLogCapture()

        when:
        def plans = []
        String diagnostic = null
        try {
            plans = ProtocolCompiler.compile([selected], [supplied], withItems(2)).plans()
        } catch (IllegalArgumentException refusal) {
            diagnostic = refusal.message
        }

        then:
        plans.size() == expectedPlans
        diagnostic == message
        log.events.collect { it.argumentArray.toList() } == expectedRefusals

        cleanup:
        log?.close()

        where:
        profileCount || expectedPlans | message                                          | expectedRefusals
        2            || 1             | null                                             | []
        3            || 0             | 'Collection exceeds the construction item limit' | [[RefusalRule.LIMIT_EXCEEDED.label(), 'compiled cache profiles']]
    }

    def "accepts erasure evidence at the compiler item bound"() {
        given:
        def endpoint = registeredEndpoint()
        def proofs = (0..<2).collect { index ->
            verifiedErasure(destination: endpoint.destination(), method: new ErasureMethodId('exact-erase-' + index))
        } as Set
        def supplied = registered(model: modelWithErasure(proofs), endpoint: endpoint)
        def bounds = withItems(2)

        when:
        def compiled = ProtocolCompiler.compile([provider()], [supplied], bounds).plans().first()

        then:
        compiled.model().routes().get(SINGLE).retention().mechanisms().get(RetentionMechanism.PROMPT_CACHE).erasures() == proofs
    }

    def "refuses registered erasure count above the compiler bound without publishing the selected route"() {
        given:
        def destination = registeredEndpoint().destination()
        def proofs = (0..<3).collect { index ->
            verifiedErasure(destination: destination, method: new ErasureMethodId('erase-' + index))
        } as Set
        def supplied = registered(model: modelWithErasure(proofs))
        def selected = provider()
        def bounds = withItems(2)


        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Collection exceeds the construction item limit'
        }
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'registered erasures')
        selected.compiled.isEmpty()

        cleanup:
        log?.close()

    }
    def "refuses #scenario against a registered operation and delivery"(String scenario, OperationRoute route) {
        given:
        def original = model()
        def changed = constraintsBuilder(route, processing(route, 1), 1)
        if (route == BATCH) {
            def previous = original.routes().get(BATCH)
            changed = RouteConstraints.builder().transport(previous.transport()).retention(previous.retention()).cache(previous.cache())
        }
        if (route == SINGLE) {
            changed.batch(new BatchLimits(8, Duration.ofMinutes(15)))
        }
        def option = route.operation() == Operation.EMBED
            ? model(operations: new OperationCapabilities([(Operation.EMBED): Set.of(Delivery.SINGLE)]),
                processing: [processing(route, 1)], routes: [(route): changed.build()])
            : model(routes: original.routes() + [(route): changed.build()])
        def supplied = registered(model: option)
        def selected = provider([PROTOCOL]) { plan(it, [batchOperations: Set.of()]) }
        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], BOUNDS)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Operation route conflicts with registered capabilities'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'operation route')
        selected.compiled.collect { it.model().identity() } == [supplied.model().identity()]

        cleanup:
        log?.close()

        where:
        scenario                                  | route
        'batch route without batch facts'         | BATCH
        'single route with batch facts'           | SINGLE
        'embedding route without embedding facts' | new OperationRoute(Operation.EMBED, Delivery.SINGLE, SINGLE.processing())
    }

    def "rejects excess registered #subject during preflight before invoking a provider"(String subject) {
        given:
        def original = model()
        def supplied = registered(model: overBoundModel(original, limited))
        def selected = provider()
        def bounds = withItems(2)
        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], bounds)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), limited.subject)
        selected.compiled.isEmpty()

        cleanup:
        log?.close()

        where:
        limited << LimitedCollection.values()
        subject = limited.subject
    }

    private static ModelRegistration overBoundModel(ModelRegistration original, LimitedCollection limited) {
        def scope = new CapabilityScope(SINGLE, Optional.empty())
        switch (limited) {
            case LimitedCollection.PROCESSING:
                return model(processing: original.processing() + original.processing().first())
            case LimitedCollection.ROUTES:
                def additional = new OperationRoute(Operation.GENERATE, Delivery.STREAM, SINGLE.processing())
                return model(routes: original.routes() + [(additional): original.routes().get(SINGLE)])
            case LimitedCollection.CACHE:
                def cache = new RouteCacheRestrictions(Set.of(CacheUse.REUSE),
                    Set.of(cacheProfile(false, 'one'), cacheProfile(false, 'two'), cacheProfile(false, 'three')))
                def route = constraintsBuilder(SINGLE, processing(SINGLE, 1), 1).cache(cache).build()
                return model(routes: original.routes() + [(SINGLE): route])
            case LimitedCollection.RESOURCES:
                def limitResources = ResourceConstraints.builder().limits(Collections.nCopies(3, resourceLimit(scope: scope))).physical([]).build()
                return model(processing: [processingBuilder(SINGLE, 1).resources(limitResources).build(), processing(BATCH, 1)])
            case LimitedCollection.PHYSICAL:
                def constraint = new PhysicalResourceConstraint(scope, topologyBuilder().build())
                def physicalResources = ResourceConstraints.builder().limits([]).physical(Collections.nCopies(3, constraint)).build()
                return model(processing: [processingBuilder(SINGLE, 1).resources(physicalResources).build(), processing(BATCH, 1)])
        }
        throw new AssertionError(limited)
    }

    private enum LimitedCollection {
        PROCESSING('processing profiles'),
        ROUTES('operation routes'),
        CACHE('route cache profiles'),
        RESOURCES('resource limits'),
        PHYSICAL('physical resource constraints')

        final String subject

        LimitedCollection(String subject) {
            this.subject = subject
        }
    }
}
