package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.catalog.fixture.CatalogTestData.retentionBuilder
import static org.libprunus.ai.catalog.fixture.CatalogTestData.verifiedErasure
import static org.libprunus.ai.clock.fixture.DurationBoundaries.FIRST_OVERFLOWING_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.MAXIMUM_NANOSECOND_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.NEGATIVE_NANOSECOND
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableSet

import java.time.Duration
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class RetentionBoundsSpec extends Specification {
    def "accepts equal retention times across the nonnegative nanosecond range"() {
        given:
        def builder = retentionBuilder(duration, duration, Set.of())

        when:
        def bounds = builder.build()

        then:
        verifyAll {
            bounds.minimumLife() == duration
            bounds.maximumRetention() == duration
            !bounds.verifiedErasure()
            bounds.erasures().isEmpty()
        }

        where:
        duration << [Duration.ZERO, MAXIMUM_NANOSECOND_DURATION]
    }

    def "rejects #invalid"() {
        given:
        def builder = retentionBuilder(minimum, maximum)
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def refusal = thrown(exception)
        refusal.message == 'Retention durations must be ordered, nonnegative and fit in nanoseconds'
        log.assertRefusal(rule.label(), 'retention durations')

        cleanup:
        log?.close()

        where:
        invalid                            | minimum                     | maximum                     || exception | rule
        'negative minimum life'            | NEGATIVE_NANOSECOND         | Duration.ZERO                || IllegalArgumentException | RefusalRule.NONNEGATIVE
        'negative maximum retention'       | Duration.ZERO               | NEGATIVE_NANOSECOND          || IllegalArgumentException | RefusalRule.NONNEGATIVE
        'minimum life above maximum'       | Duration.ofNanos(1)         | Duration.ZERO                || IllegalArgumentException | RefusalRule.NONNEGATIVE
        'an overflowing maximum retention' | Duration.ZERO               | FIRST_OVERFLOWING_DURATION   || IllegalArgumentException | RefusalRule.NANOSECOND_RANGE
    }

    def "owns the supplied erasure facts at their item limit"() {
        given:
        def profile = withItems(cap)
        def original = erasures(cap)
        def expected = Set.copyOf(original)

        when:
        def bounds = retentionBuilder(Duration.ZERO, Duration.ofNanos(1), original, construction, profile).build()
        original.clear()

        then:
        verifyAll {
            bounds.verifiedErasure()
            bounds.erasures().size() == expected.size()
            bounds.erasures().every { expected.contains(it) }
        }


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "rejects the first erasure fact over the item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def original = unreadableSet(cap + 1)

        when:
        retentionBuilder(Duration.ZERO, Duration.ofNanos(1), original, construction, bounds).build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "verified erasure is derived from the retained evidence set"() {
        given:
        def builder = retentionBuilder(Duration.ZERO, Duration.ofNanos(1), evidence)

        when:
        def bounds = builder.build()

        then:
        bounds.erasures() == evidence
        bounds.verifiedErasure() == verified

        where:
        evidence                 || verified
        Set.of()                 || false
        Set.of(verifiedErasure()) || true
    }

    def "building retention bounds retains the maximum retention period"() {
        given:
        def builder = retentionBuilder()

        when:
        def first = builder.build()

        then:
        first.maximumRetention() == Duration.ofMinutes(1)
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(retentionBuilder())

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    private static Set<VerifiedErasure> erasures(int count) {
        (0..<count).collect { verifiedErasure(method: new ErasureMethodId('erase-' + it)) }.toSet()
    }
}
