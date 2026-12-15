package org.libprunus.ai.cost

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withRegionLength
import static org.libprunus.ai.cost.fixture.CostFacts.match
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.request.fixture.RequestTestData.UNPAIRED_HIGH_SURROGATE

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.routing.limits.RegionLimits
import spock.lang.Specification

class PriceMatchSpec extends Specification {

    def "the #profile price region profile accepts exactly #cap UTF-16 units without a refusal"() {
        given:
        def builder = profile.builder()
        def region = 'R'.repeat(cap)
        def log = new RefusalLogCapture('org.libprunus.ai')

        when:
        builder.region(region)

        then:
        verifyAll {
            builder.@region == region
            log.events.isEmpty()
        }

        cleanup:
        log?.close()

        where:
        profile         || cap
        Profile.DEFAULT || 64
        Profile.LOWERED || 8
        Profile.RAISED  || 64
    }

    def "the #profile price region profile refuses #scenario before replacing its region"() {
        given:
        def builder = profile.builder().region('north')
        def log = new RefusalLogCapture('org.libprunus.ai')

        when:
        builder.region(input)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            builder.@region == 'north'
            log.assertRefusal(rule.label(), 'region', probe)
        }

        cleanup:
        log?.close()

        where:
        profile         | scenario                | input                                 | probe                   || rule                           | message
        Profile.DEFAULT | 'one excess unit'       | PROBE.padRight(Profile.DEFAULT.regionCap() + 1, 'x') | PROBE || RefusalRule.UTF16_LENGTH_LIMIT | 'Invalid region'
        Profile.LOWERED | 'one excess unit'       | 'R'.repeat(Profile.LOWERED.regionCap() + 1) | 'R'.repeat(Profile.LOWERED.regionCap() + 1) || RefusalRule.UTF16_LENGTH_LIMIT | 'Invalid region'
        Profile.RAISED  | 'one excess unit'       | PROBE.padRight(Profile.RAISED.regionCap() + 1, 'x') | PROBE || RefusalRule.UTF16_LENGTH_LIMIT | 'Invalid region'
        Profile.LOWERED | 'in-range malformed text' | UNPAIRED_HIGH_SURROGATE              | UNPAIRED_HIGH_SURROGATE || RefusalRule.INVALID_SYNTAX | 'Invalid region'
        Profile.LOWERED | 'oversized malformed text' | 'R'.repeat(Profile.LOWERED.regionCap()) + UNPAIRED_HIGH_SURROGATE | UNPAIRED_HIGH_SURROGATE || RefusalRule.UTF16_LENGTH_LIMIT | 'Invalid region'
    }

    def "requires a nonempty region name before replacing the accepted region"() {
        given:
        def builder = PriceMatch.builder().region('north')
        def log = new RefusalLogCapture('org.libprunus.ai')

        when:
        builder.region('')

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Invalid region'
        builder.@region == 'north'
        log.assertRefusal(RefusalRule.INVALID_SYNTAX.label(), 'region')

        cleanup:
        log?.close()
    }

    def "a null region is refused without replacing the prior region"() {
        given:
        def fact = match()
        def builder = PriceMatch.builder().model(fact.model()).revision(fact.revision())
            .operation(fact.operation()).processing(fact.processing()).region(fact.region()).rule(fact.rule())
        def log = new RefusalLogCapture()

        when:
        builder.region(null)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Region is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'region')
        builder.build().region() == fact.region()

        cleanup:
        log?.close()
    }

    def "building a price match requires #subject"() {
        given:
        def match = match()
        def fields = [model: match.model(), revision: match.revision(), operation: match.operation(),
            processing: match.processing(), region: match.region(), rule: match.rule()]
        def builder = PriceMatch.builder()
        fields.findAll { key, value -> key != omitted }.each { key, value -> builder."${key}"(value) }
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        omitted      || subject      | message
        'model'      || 'model key'  | 'Model key is required'
        'revision'   || 'revision'   | 'Revision is required'
        'operation'  || 'operation'  | 'Operation is required'
        'processing' || 'processing' | 'Processing is required'
        'region'     || 'region'     | 'Region is required'
        'rule'       || 'rule'       | 'Rule is required'
    }

    def "building a price match retains all matching fields"() {
        given:
        def identity = match()
        def builder = PriceMatch.builder().model(identity.model()).revision(identity.revision())
                .operation(identity.operation()).processing(identity.processing())
                .region(identity.region()).rule(identity.rule())

        when:
        def original = builder.build()

        then:
        original == identity
    }

    def "refuses to publish a price match twice from one builder"() {
        given:
        def identity = match()
        def builder = spentBuilder(PriceMatch.builder().model(identity.model()).revision(identity.revision())
                .operation(identity.operation()).processing(identity.processing())
                .region(identity.region()).rule(identity.rule()))

        when:
        builder.build()

        then:
        def error = thrown(IllegalStateException)
        error.message == 'The builder has already been used'
    }

    private enum Profile {
        DEFAULT(ConstructionBounds.PROFILE),
        LOWERED(withRegionLength(8)),
        RAISED(withRegionLength(RegionLimits.MAXIMUM_LENGTH + 1))

        private final ConstructionBounds bounds

        Profile(ConstructionBounds bounds) {
            this.bounds = bounds
        }

        int regionCap() {
            Math.min(bounds.regionLength(), RegionLimits.MAXIMUM_LENGTH)
        }

        PriceMatch.Builder builder() {
            this == DEFAULT ? PriceMatch.builder() : PriceMatch.builder(bounds)
        }
    }
}
