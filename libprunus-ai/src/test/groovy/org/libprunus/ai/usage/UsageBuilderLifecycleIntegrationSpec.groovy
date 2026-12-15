package org.libprunus.ai.usage

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class UsageBuilderLifecycleIntegrationSpec extends Specification {
    def "#kind rejects a second build after the first build refuses missing evidence"() {
        given:
        def builder = kind.builder()
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        builder.build()

        then:
        def initial = thrown(IllegalArgumentException)
        initial.message == message

        when:
        builder.build()

        then:
        def repeat = thrown(IllegalStateException)
        repeat.message == 'The builder has already been used'
        log.events.last().argumentArray.toList() == [RefusalRule.BUILDER_LIFECYCLE.label(), subject]

        cleanup:
        log?.close()

        where:
        kind                   || message                         | subject
        BuilderKind.GROUP      || 'Observation count is required' | 'metering group'
        BuilderKind.USAGE      || 'Write tier shape is required'   | 'normalized usage'
        BuilderKind.NORMALIZER || 'Input partition is required'   | 'usage normalizer'
    }

    def "missing quantity coverage refuses reuse after a successful build"() {
        given:
        def builder = MissingQuantities.builder().unreported(2G)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        def retained = builder.build()

        then:
        retained.unreported() == 2G
        log.events.isEmpty()

        when:
        builder.build()

        then:
        def repeat = thrown(IllegalStateException)
        repeat.message == 'The builder has already been used'
        log.assertRefusal(RefusalRule.BUILDER_LIFECYCLE.label(), 'missing quantities')

        cleanup:
        log?.close()
    }

    private enum BuilderKind {
        GROUP, USAGE, NORMALIZER

        Object builder() {
            switch (this) {
                case GROUP -> MeteringGroup.builder()
                case USAGE -> NormalizedUsage.builder()
                case NORMALIZER -> UsageNormalizer.builder()
            }
        }
    }
}
