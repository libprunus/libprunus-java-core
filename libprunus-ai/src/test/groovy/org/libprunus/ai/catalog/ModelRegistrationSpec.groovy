package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.catalog.fixture.CatalogTestData.completeRegistrationBuilder
import static org.libprunus.ai.catalog.fixture.CatalogTestData.constraints
import static org.libprunus.ai.catalog.fixture.CatalogTestData.identity
import static org.libprunus.ai.catalog.fixture.CatalogTestData.processing
import static org.libprunus.ai.catalog.fixture.CatalogTestData.reasoningBuilder
import static org.libprunus.ai.catalog.fixture.CatalogTestData.registrationBuilder
import static org.libprunus.ai.catalog.fixture.CatalogTestData.toolOutputBuilder
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withDisplayNameLength
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableMap

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.identity.ProtocolId
import org.libprunus.ai.identity.ToolNamingRuleId
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import spock.lang.Specification

class ModelRegistrationSpec extends Specification {
    private enum RegistrationCollection {
        PROCESSING,
        ROUTES

        void oversized(ModelRegistration.Builder builder, ProcessingProfile profile, Map routes, int size) {
            switch (this) {
                case PROCESSING:
                    builder.processing(unreadableList(size)).routes(routes)
                    return
                case ROUTES:
                    builder.processing([profile]).routes(unreadableMap(size))
                    return
            }
            throw new AssertionError(this)
        }
    }

    def "retains the provider's remote model spelling under either registered-key alphabet"() {
        given:
        def name = 'Café Model 🪁'
        def builder = completeRegistrationBuilder(identity('kite', 'original'), 1, ConstructionEntryPoint.CONFIGURED, bounds)

        when:
        def registration = builder.remoteModel(name).build()

        then:
        registration.remoteModel() == name

        where:
        bounds << [org.libprunus.ai.construction.ConstructionBounds.PROFILE,
            org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.unrestrictedIdentifiers()]
    }

    def "route facts resolve an independently constructed route and exclude a sibling"() {
        given:
        def profile = processing(SINGLE, 1)
        def facts = constraints(SINGLE, profile, 1)
        def registration = completeRegistrationBuilder(identity('kite', 'original'), 1)
            .processing([profile]).routes([(SINGLE): facts]).build()
        def equivalent = new OperationRoute(SINGLE.operation(), SINGLE.delivery(), new ProcessingId(SINGLE.processing().text()))
        def sibling = new OperationRoute(SINGLE.operation(), SINGLE.delivery(), new ProcessingId('sibling-processing'))

        when:
        def routes = registration.routes()

        then:
        routes.get(equivalent) == facts
        !routes.containsKey(sibling)
    }

    def "owns processing profiles and routes at their respective item limits"() {
        given:
        def bounds = withItems(cap)
        def model = identity('kite', 'original')
        def profiles = profilesAtLimit(cap)
        def routes = routesFor(profiles)
        def expectedRoutes = Map.copyOf(routes)
        def expectedProfiles = List.copyOf(profiles)

        when:
        def registration = registrationBuilder(model, 1, Set.of(Delivery.SINGLE, Delivery.STREAM), construction, bounds)
            .processing(profiles).routes(routes).build()
        routes.clear()
        profiles.clear()

        then:
        verifyAll {
            int profileCount = registration.processing().size()
            boolean profileIdsMatch = registration.processing()*.id() == expectedProfiles*.id()
            boolean resourceLimitsMatch = registration.processing().collect { it.resources().limits() } ==
                expectedProfiles.collect { it.resources().limits() }
            int routeCount = registration.routes().size()
            boolean routeKeysMatch = registration.routes().keySet() == expectedRoutes.keySet()
            boolean requestBudgetsMatch = registration.routes().collectEntries { route, facts -> [(route): facts.transport().encodedRequestBytes()] } ==
                expectedRoutes.collectEntries { route, facts -> [(route): facts.transport().encodedRequestBytes()] }
            profileCount == cap
            profileIdsMatch
            resourceLimitsMatch
            routeCount == cap
            routeKeysMatch
            requestBudgetsMatch
        }


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "rejects the first #collection entry over the registration item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def profile = processing(SINGLE, 1)
        def validRoutes = [(SINGLE): constraints(SINGLE, profile, 1)]
        def builder = registrationBuilder(identity('kite', 'original'), 1, Set.of(Delivery.SINGLE), construction, bounds)
        collection.oversized(builder, profile, validRoutes, cap + 1)

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'

        where:
        [[construction, cap], collection] << [[[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]], RegistrationCollection.values().toList()].combinations()
    }

    def "preserves a display name at the UTF-16 cap"() {
        given:
        def bounds = withDisplayNameLength(cap)
        def displayName = 'x'.repeat(cap - 2) + '🪁'
        def builder = completeRegistrationBuilder(identity('kite', 'original'), 1, construction, bounds).displayName(displayName)

        when:
        def registration = builder.build()

        then:
        registration.displayName() == displayName

        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, 1_024], [ConstructionEntryPoint.CONFIGURED, 8], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "rejects the first UTF-16 unit over the display name cap"() {
        given:
        def bounds = withDisplayNameLength(cap)
        def displayName = 'x'.repeat(cap - 1) + '🪁'
        def builder = completeRegistrationBuilder(identity('kite', 'original'), 1, construction, bounds).displayName(displayName)

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Display name exceeds the UTF-16 length limit'

        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, 1_024], [ConstructionEntryPoint.CONFIGURED, 8], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "building a registration retains the model identity"() {
        given:
        def builder = completeRegistrationBuilder(identity('kite', 'original'), 1)

        when:
        def first = builder.build()

        then:
        first.identity() == identity('kite', 'original')
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(completeRegistrationBuilder(identity('kite', 'original'), 1))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    private static List<ProcessingProfile> profilesAtLimit(int count) {
        (0..<count).collect { processing(routeAt(it), 1) }
    }

    private static Map<OperationRoute, RouteConstraints> routesFor(List<ProcessingProfile> profiles) {
        profiles.withIndex().collectEntries { profile, index ->
            def route = new OperationRoute(Operation.GENERATE, Delivery.SINGLE, profile.id())
            [(route): constraints(route, profile, index + 1)]
        }
    }

    private static OperationRoute routeAt(int index) {
        new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('kite-route-' + index))
    }

    def "model registration equality compares #scenario by value"() {
        given:
        def original = comparisonRegistration([:])
        def compared = changes?.with { row -> comparisonRegistration(row) }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        scenario | changes || equal
        'independent equivalent' | [:] || true
        'identity' | [identity: identity('kite', 'alternate')] || false
        'display name' | [displayName: 'Alternate inventory'] || false
        'endpoint' | [endpoint: new EndpointId('alternate-endpoint')] || false
        'protocol' | [protocol: new ProtocolId('alternate-protocol')] || false
        'remote model' | [remoteModel: 'alternate-model'] || false
        'naming rule' | [namingRule: new ToolNamingRuleId('alternate-naming')] || false
        'operations' | [operations: new OperationCapabilities([(Operation.GENERATE): Set.of(Delivery.SINGLE)])] || false
        'tools and output' | [toolsAndOutput: toolOutputBuilder().answers(Set.of(AnswerKind.JSON_OBJECT)).build()] || false
        'search' | [search: SearchCapabilities.builder().domains([(SearchMode.OFFLINE): new SearchDomains.All()]).build()] || false
        'reasoning' | [reasoning: reasoningBuilder().summaries(true).build()] || false
        'processing' | [processing: [processing(SINGLE, 2)]] || false
        'routes' | [routes: [(SINGLE): constraints(SINGLE, processing(SINGLE, 1), 2)]] || false
        'null' | null || false
    }

    private static ModelRegistration comparisonRegistration(Map changes) {
        def builder = completeRegistrationBuilder(identity('kite', 'original'), 1)
        changes.each { field, value -> builder."$field"(value) }
        builder.build()
    }
}
