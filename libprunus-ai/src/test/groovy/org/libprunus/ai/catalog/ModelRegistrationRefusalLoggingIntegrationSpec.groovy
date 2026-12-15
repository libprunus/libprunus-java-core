package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.catalog.fixture.CatalogTestData.completeRegistrationBuilder
import static org.libprunus.ai.catalog.fixture.CatalogTestData.identity
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withIdentifierLength
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableMap

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class ModelRegistrationRefusalLoggingIntegrationSpec extends Specification {
    def "model registration logs the specific #field collection before traversal"() {
        given:
        def bounds = withItems(2)
        def builder = completeRegistrationBuilder(identity('kite', 'current'), 1, ConstructionEntryPoint.CONFIGURED, bounds)
        field.set(builder, entries)
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), subject)

        cleanup:
        log?.close()

        where:
        field                      | entries            || subject
        CollectionField.PROCESSING | unreadableList(3) || 'processing'
        CollectionField.ROUTES     | unreadableMap(3)  || 'routes'
    }

    def "model registration logs the remote model field when its identifier exceeds the selected limit"() {
        given:
        def bounds = withIdentifierLength(32)
        def builder = completeRegistrationBuilder(identity('kite', 'current'), 1, ConstructionEntryPoint.CONFIGURED, bounds)
                .remoteModel(PROBE + 'x' * 32)
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid registered identifier'
        log.assertRefusal(RefusalRule.UTF16_LENGTH_LIMIT.label(), 'remote model', PROBE)

        cleanup:
        log?.close()
    }

    def "model registration logs the missing route entry without changing the caller map"() {
        given:
        def builder = completeRegistrationBuilder(identity('kite', 'current'), 1)
        Map callerRoutes = [(SINGLE): null]
        builder.routes(callerRoutes)
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        thrown(NullPointerException)
        callerRoutes.size() == 1
        callerRoutes.containsKey(SINGLE)
        callerRoutes[SINGLE] == null
        log.assertRefusal(RefusalRule.REQUIRED_ENTRY_MISSING.label(), 'routes')

        cleanup:
        log?.close()
    }

    def "a registration keeps its routes when the caller map changes after build"() {
        given:
        def builder = completeRegistrationBuilder(identity('kite', 'current'), 1)
        def original = builder.build().routes()
        def callerRoutes = new HashMap(original)
        def rebuilt = completeRegistrationBuilder(identity('kite', 'current'), 1).routes(callerRoutes).build()

        when:
        callerRoutes.clear()

        then:
        rebuilt.routes() == original
        !rebuilt.routes().isEmpty()
        rebuilt.routes().size() == original.size()
        callerRoutes.isEmpty()
    }

    private enum CollectionField {
        PROCESSING, ROUTES

        void set(ModelRegistration.Builder builder, Object value) {
            switch (this) {
                case PROCESSING:
                    builder.processing(value)
                    return
                case ROUTES:
                    builder.routes(value)
                    return
            }
            throw new AssertionError(this)
        }
    }
}
