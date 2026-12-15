package org.libprunus.ai.cost

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withIdentifierLength
import static org.libprunus.ai.cost.Overlap.SEPARATE
import static org.libprunus.ai.cost.WriteAccounting.ADDED_TO_ORDINARY
import static org.libprunus.ai.cost.fixture.CostFacts.*
import static org.libprunus.ai.usage.Dimension.OUTPUT

import org.libprunus.ai.identity.PriceVersionId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class PriceVersionSpec extends Specification {

    def "a price version indexes the configured catalog identity and version together"() {
        given:
        def bounds = withIdentifierLength(257)
        def text = 'c'.repeat(257)
        def catalog = new CatalogId(text, bounds)
        def version = new PriceVersionId('price-a')
        def identity = new PriceIdentity(catalog, version)
        def equivalent = new PriceIdentity(new CatalogId(text, bounds), version)
        def siblingCatalog = new PriceIdentity(new CatalogId('sibling-catalog', bounds), version)
        def siblingVersion = new PriceIdentity(catalog, new PriceVersionId('price-b'))
        def builder = versionBuilder('price-a', [schedule(terms([rate(OUTPUT, 1.00)]))]).identity(identity)

        when:
        def price = builder.build()
        def index = [(price.identity()): price]

        then:
        price.identity().catalog() == catalog
        price.identity().version() == version
        index.get(equivalent) == price
        !index.containsKey(siblingCatalog)
        !index.containsKey(siblingVersion)
    }

    def "a price version requires #subject before compiling schedules"() {
        given:
        def configured = versionBuilder('price-a', [schedule(terms())]).build()
        def builder = PriceVersion.builder()
        def values = [identity: configured.identity(), schedules: configured.schedules()]
        values.findAll { key, value -> key != omitted }.each { key, value -> builder."${key}"(value) }
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        omitted         || subject          | message
        'identity'      || 'identity'       | 'Identity is required'
        'schedules'     || 'schedules'      | 'Schedules are required'
    }

    def "refuses duplicate schedule matches at price construction"() {
        given:
        def original = schedule(terms([rate(OUTPUT, 1.00)]), match())
        def duplicate = schedule(terms([rate(OUTPUT, 2.00)]), match())

        when:
        versionBuilder('price-a', [original, duplicate]).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Duplicate full price match'
    }

    def "refuses inconsistent search billing evidence under one metering rule (#difference)"() {
        given:
        def first = schedule(terms([], ADDED_TO_ORDINARY, SEPARATE, SEPARATE,
                [searchRate(0.25, 'billable-request', 'conversion-a')]))
        def second = schedule(terms([], ADDED_TO_ORDINARY, SEPARATE, SEPARATE,
                [searchRate(0.35, unit, conversion)]), match(region: 'region-b'))

        when:
        versionBuilder('price-a', [first, second]).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'A metering rule requires one search unit and conversion'

        where:
        difference   | unit               | conversion
        'unit'       | 'billable-batch'   | 'conversion-a'
        'conversion' | 'billable-request' | 'conversion-b'
    }

    def "a contextual band's conflicting search billing evidence refuses price registration"() {
        given:
        def independent = terms([], ADDED_TO_ORDINARY, SEPARATE, SEPARATE,
            [searchRate(0.25, 'billable-request', 'conversion-a')])
        def contextual = terms([], ADDED_TO_ORDINARY, SEPARATE, SEPARATE,
            [searchRate(0.25, 'billable-request', 'conversion-b')])
        def baseline = schedule(independent)
        def other = banded(terms(), [(SMALL): contextual, (LARGE): contextual],
            new MissingContextBand.Unpriced(), match(region: 'region-b')).build()

        when:
        versionBuilder('price-a', [baseline, other]).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'A metering rule requires one search unit and conversion'
    }

    def "accepts different regional rates with the same search unit and conversion"() {
        given:
        def first = schedule(terms([], ADDED_TO_ORDINARY, SEPARATE, SEPARATE, [searchRate(0.25)]))
        def second = schedule(terms([], ADDED_TO_ORDINARY, SEPARATE, SEPARATE, [searchRate(0.35)]),
                match(region: 'region-b'))

        when:
        def price = versionBuilder('price-a', [first, second]).build()

        then:
        price.schedules() == [first, second]
    }

    def "building a price catalog version retains its schedules"() {
        given:
        def registered = schedule(terms([rate(OUTPUT, 1.00)]))
        def builder = versionBuilder('price-a', [registered])

        when:
        def original = builder.build()

        then:
        original.schedules() == [registered]
    }

    def "refuses to publish a catalog version twice from one builder"() {
        given:
        def registered = schedule(terms([rate(OUTPUT, 1.00)]))
        def builder = spentBuilder(versionBuilder('price-a', [registered]))

        when:
        builder.build()

        then:
        def error = thrown(IllegalStateException)
        error.message == 'The builder has already been used'
    }
}
