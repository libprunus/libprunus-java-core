package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import org.libprunus.ai.catalog.CacheMechanism
import org.libprunus.ai.catalog.CacheProfile
import org.libprunus.ai.catalog.CacheReuseControl
import org.libprunus.ai.catalog.CacheUse
import org.libprunus.ai.catalog.MediaKind
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.catalog.RetentionMechanism
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.*
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.protocol.InputTokenCounting
import org.libprunus.ai.protocol.ProtocolCompiler
import org.libprunus.ai.protocol.ProtocolPlan
import org.libprunus.ai.schema.Strictness
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ResponsesProtocolSpec extends Specification {
    private static final OperationRoute ROUTE = new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('selected'))

    private static final ProtocolId LOCAL_PROTOCOL = new ProtocolId('llama-cpp-responses')
    private static final ProtocolId CLOUD_PROTOCOL = new ProtocolId('openai-responses')
    private static final String CLOUD_ORIGIN = 'https://api.openai.com'
    private static final String LOCAL_ORIGIN = 'https://models.example.org'
    private static final OperationRoute BATCH_ROUTE = new OperationRoute(Operation.GENERATE, Delivery.BATCH, new ProcessingId('selected'))

    private static ProtocolPlan compiled(Map changes) {
        ResponsesProtocol.provider().compile(registrationFor(ROUTE, changes))
    }

    private static ProtocolPlan compiledByCompiler(OperationRoute route, Map changes) {
        ProtocolCompiler.compile([OpenAi.protocols()], [registrationFor(route, changes)], ConstructionBounds.PROFILE).plans().first()
    }

    def "explicit compilation issues the Responses artifact and one projection for the registered route"() {
        given:
        def route = new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('selected'))
        def registration = registrationFor(route)

        when:
        def plans = ProtocolCompiler.compile([OpenAi.protocols()], [registration], ConstructionBounds.PROFILE).plans()

        then:
        verifyAll {
            plans.size() == 1
            plans.first().adapter().name().text() == 'libprunus-ai-openai'
            plans.first().projection(route) instanceof ResponsesCallProjection
            plans.first().projection(route).blocks instanceof ResponsesBlockProjection
            plans.first().batchOperations().empty
            ResponsesProtocol.provider().protocols() == [CLOUD_PROTOCOL, LOCAL_PROTOCOL]
        }
    }

    def "the #protocol #delivery route installs the expected projection and counting capability"() {
        given:
        def route = new OperationRoute(Operation.GENERATE, delivery, new ProcessingId('selected'))

        when:
        def plan = compiledByCompiler(route, [protocol:protocol, origin:origin])

        then:
        verifyAll {
            plan.endpoint().origin() == URI.create(origin)
            plan.projection(route).class == installed
            (plan.projection(route) instanceof InputTokenCounting) == counting
        }

        where:
        protocol       | origin       | delivery        || installed                | counting
        CLOUD_PROTOCOL | CLOUD_ORIGIN | Delivery.SINGLE || ResponsesCallProjection | true
        CLOUD_PROTOCOL | 'https://example.org' | Delivery.SINGLE || ResponsesCallProjection | true
        CLOUD_PROTOCOL | CLOUD_ORIGIN | Delivery.STREAM || ResponsesCallProjection | true
        CLOUD_PROTOCOL | CLOUD_ORIGIN | Delivery.BATCH  || ResponsesBlockProjection | false
        LOCAL_PROTOCOL | LOCAL_ORIGIN | Delivery.SINGLE || ResponsesCallProjection | true
        LOCAL_PROTOCOL | LOCAL_ORIGIN | Delivery.STREAM || ResponsesCallProjection | true
    }

    def "a registration qualifying every media kind compiles to one projection for the route"() {
        given:
        def route = new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('selected'))
        def registration = registrationFor(route, [mediaKinds:MediaKind.values().toList()])

        when:
        def plans = ProtocolCompiler.compile([OpenAi.protocols()], [registration], ConstructionBounds.PROFILE).plans()

        then:
        verifyAll {
            plans.size() == 1
            plans.first().model().toolsAndOutput().media() == EnumSet.allOf(MediaKind)
            plans.first().projection(route) instanceof ResponsesCallProjection
        }
    }

    def "registration refuses missing applicable retention or an unsupported operation"() {
        given:
        def route = new OperationRoute(operation, Delivery.SINGLE, new ProcessingId('selected'))
        def registration = registrationFor(route, changes)

        when:
        ProtocolCompiler.compile([OpenAi.protocols()], [registration], ConstructionBounds.PROFILE)

        then:
        thrown(IllegalArgumentException)

        where:
        operation          | changes
        Operation.GENERATE | [omit:RetentionMechanism.PROMPT_CACHE]
        Operation.GENERATE | [omit:RetentionMechanism.STORED_RESPONSE]
        Operation.GENERATE | [omit:RetentionMechanism.GRAMMAR_CACHE]
        Operation.RERANK   | [:]
    }

    def "direct compilation preserves the registered origin"() {
        when:
        def plan = compiled(changes)

        then:
        verifyAll {
            plan.endpoint().origin() == URI.create(origin)
            plan.projection(ROUTE) instanceof ResponsesCallProjection
            plan.routeSupport(ROUTE).encodableSearchModes() == Set.of(SearchMode.NETWORK, SearchMode.OFFLINE)
        }

        where:
        changes                        || origin
        [:]                            || CLOUD_ORIGIN
        [origin:'https://example.org'] || 'https://example.org'
    }

    def "a profile of another protocol, protected block or physical slot is refused before any plan is built"() {
        when:
        compiled(changes)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Unsupported Responses profile'

        where:
        changes << [
            [protocol:new ProtocolId('other-protocol')],
            [blocks:[protectedBlock(ROUTE)]],
            [physical:true]
        ]
    }

    def "strict schemas offered without grammar cache retention are refused"() {
        when:
        compiled([omit:RetentionMechanism.GRAMMAR_CACHE, strictness:strictness])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Missing Responses retention facts'

        where:
        strictness << [Set.of(Strictness.STRICT), Set.of(Strictness.STRICT, Strictness.RELAXED)]
    }

    def "relaxed-only schemas compile without grammar cache retention while strict ones keep it"() {
        when:
        def relaxed = compiled([omit:RetentionMechanism.GRAMMAR_CACHE, strictness:Set.of(Strictness.RELAXED)])
        def strict = compiled([strictness:Set.of(Strictness.STRICT)])

        then:
        verifyAll {
            relaxed.projection(ROUTE) instanceof ResponsesCallProjection
            strict.projection(ROUTE) instanceof ResponsesCallProjection
        }
    }

    def "a transport budget exactly at the JSON limit is accepted"() {
        when:
        def plan = compiled([transportBytes:(long) Bytes.MAXIMUM_SIZE])

        then:
        plan.projection(ROUTE) instanceof ResponsesCallProjection
    }

    def "a transport budget one byte above the JSON limit is refused"() {
        when:
        compiled([transportBytes:Bytes.MAXIMUM_SIZE + 1L])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Responses request exceeds the JSON budget'
    }

    def "the cloud policy compiles the cloud origin and the local policy compiles the registered origin whichever it is"() {
        given:
        def changes = [protocol:protocol, origin:origin]

        when:
        def plan = compiled(changes)

        then:
        verifyAll {
            plan.endpoint().origin() == URI.create(origin)
            plan.projection(ROUTE) instanceof InputTokenCounting
            plan.batchOperations().empty
        }

        where:
        protocol       | origin
        CLOUD_PROTOCOL | CLOUD_ORIGIN
        LOCAL_PROTOCOL | LOCAL_ORIGIN
        LOCAL_PROTOCOL | CLOUD_ORIGIN
    }

    def "the cloud policy preserves the registered local origin"() {
        when:
        def plan = compiled([protocol:CLOUD_PROTOCOL, origin:LOCAL_ORIGIN])

        then:
        plan.endpoint().origin() == URI.create(LOCAL_ORIGIN)
    }

    def "the local policy compiles without #omitted when the route disables caching"() {
        given:
        def cache = CacheProfile.builder().domain(new CacheDomain('automatic'))
            .mechanism(CacheMechanism.DISABLED_EXPLICIT).allowedUses(Set.of(CacheUse.DISABLED))
            .boundaries(Set.of()).reuseControls(Set.of()).clearControls(Set.of()).build()

        when:
        def plan = compiledByCompiler(ROUTE,
            [protocol: LOCAL_PROTOCOL, origin: LOCAL_ORIGIN, omit: omitted, processingCache: cache, routeCaches: [cache]])

        then:
        verifyAll {
            plan.projection(ROUTE) instanceof InputTokenCounting
            plan.routeSupport(ROUTE).cache().allowedUses() == Set.of(CacheUse.DISABLED)
            !plan.model().routes().get(ROUTE).retention().mechanisms().containsKey(omitted)
        }

        where:
        omitted << [RetentionMechanism.STORED_RESPONSE, RetentionMechanism.PROMPT_CACHE]
    }

    def "a batch route compiles under the cloud policy with its file operations"() {
        when:
        def plan = compiledByCompiler(BATCH_ROUTE, [protocol:CLOUD_PROTOCOL])

        then:
        verifyAll {
            plan.projection(BATCH_ROUTE) instanceof ResponsesBlockProjection
            !plan.batchOperations().empty
        }
    }

    def "a batch route under the local policy is refused and no plan is built"() {
        when:
        compiledByCompiler(BATCH_ROUTE, [protocol:LOCAL_PROTOCOL, origin:LOCAL_ORIGIN])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Protocol compilation failed'
    }

    def "only the cloud protocol can force its encodable search modes"() {
        when:
        def plan = compiled([protocol:protocol, origin:origin, canForceSearch:true])

        then:
        plan.routeSupport(ROUTE).forcedSearchModes() == forced

        where:
        protocol       | origin       || forced
        CLOUD_PROTOCOL | CLOUD_ORIGIN || Set.of(SearchMode.NETWORK, SearchMode.OFFLINE)
        LOCAL_PROTOCOL | LOCAL_ORIGIN || Set.of()
    }

    def "a local registration declaring forced search is refused by the compiler"() {
        when:
        compiledByCompiler(ROUTE, [protocol:LOCAL_PROTOCOL, origin:LOCAL_ORIGIN, canForceSearch:true])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Forced search modes must be encodable on the route'
    }

    def "a local registration without forced search is accepted by the compiler"() {
        when:
        def plan = compiledByCompiler(ROUTE, [protocol:LOCAL_PROTOCOL, origin:LOCAL_ORIGIN, canForceSearch:false])

        then:
        plan.routeSupport(ROUTE).forcedSearchModes().empty
    }

    def "the search modes encoded are the fixed pair for the cloud policy and exactly the declared ones for the local policy"() {
        when:
        def plan = compiled([protocol:protocol, origin:origin, searchDomains:declared])

        then:
        plan.routeSupport(ROUTE).encodableSearchModes() == encoded

        where:
        protocol       | origin       | declared                                                                          || encoded
        CLOUD_PROTOCOL | CLOUD_ORIGIN | [(SearchMode.NETWORK):new SearchDomains.All()]                                      || Set.of(SearchMode.NETWORK, SearchMode.OFFLINE)
        LOCAL_PROTOCOL | LOCAL_ORIGIN | [(SearchMode.NETWORK):new SearchDomains.All()]                                      || Set.of(SearchMode.NETWORK)
        LOCAL_PROTOCOL | LOCAL_ORIGIN | [(SearchMode.OFFLINE):new SearchDomains.All()]                                      || Set.of(SearchMode.OFFLINE)
        LOCAL_PROTOCOL | LOCAL_ORIGIN | [(SearchMode.NETWORK):new SearchDomains.All(), (SearchMode.OFFLINE):new SearchDomains.All()] || Set.of(SearchMode.NETWORK, SearchMode.OFFLINE)
    }

    def "the cloud policy installs its automatic cache profile while the local policy keeps the registered route cache"() {
        when:
        def plan = compiled([protocol:protocol, origin:origin])
        def registered = plan.model().routes().get(ROUTE).cache()
        def support = plan.routeSupport(ROUTE).cache()

        then:
        verifyAll {
            !registered.profiles().empty
            (support == registered) == sameAsRegistered
            support.allowedUses().contains(CacheUse.DISABLED) == automatic
            support.profiles().any { it.reuseControls().contains(CacheReuseControl.AUTOMATIC) } == automatic
        }

        where:
        protocol       | origin       || sameAsRegistered | automatic
        CLOUD_PROTOCOL | CLOUD_ORIGIN || false            | true
        LOCAL_PROTOCOL | LOCAL_ORIGIN || true             | false
    }
}
