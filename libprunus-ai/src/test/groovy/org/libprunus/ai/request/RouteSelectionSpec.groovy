package org.libprunus.ai.request

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withIdentifierLength
import static org.libprunus.ai.identity.fixture.IdentityTestData.model
import static org.libprunus.ai.request.fixture.RequestTestData.routeSelectionBuilder

import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class RouteSelectionSpec extends Specification {
    def "building a route selection retains the model identity"() {
        given:
        def builder = routeSelectionBuilder()

        when:
        def first = builder.build()

        then:
        first.model() == model()
    }

    def "route selection refuses a missing #field"() {
        given:
        def builder = routeSelectionBuilder()
        def log = new RefusalLogCapture()

        when:
        builder."${field}"(null)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), field)

        cleanup:
        log?.close()

        where:
        field        || message
        'model'      || 'Model is required'
        'processing' || 'Processing is required'
        'delivery'   || 'Delivery is required'
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(routeSelectionBuilder())

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    def "configured route processing identifier retains the inclusive #cap unit limit"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * cap

        when:
        def value = RouteSelection.builder().model(model()).processing(new ProcessingId(text, bounds)).delivery(Delivery.SINGLE).build()

        then:
        value.processing().text() == text

        where:
        cap << [32, 257]
    }

    def "configured route processing identifier refuses the first unit over #cap"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * (cap + 1)

        when:
        new ProcessingId(text, bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid registered identifier'

        where:
        cap << [32, 257]
    }
}
