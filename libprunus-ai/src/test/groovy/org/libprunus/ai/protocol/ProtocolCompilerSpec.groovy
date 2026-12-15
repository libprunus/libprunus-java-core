package org.libprunus.ai.protocol

import static org.libprunus.ai.catalog.fixture.CatalogTestData.*
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.*

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.ProtocolId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.routing.fixture.TraversalGuardedInputs
import spock.lang.Specification

class ProtocolCompilerSpec extends Specification {
    private static final ConstructionBounds BOUNDS = ConstructionBounds.PROFILE
    private static final ProtocolId OTHER = new ProtocolId('unselected-fixture')

    def "compiles each selected registration once and merges identical naming limits"() {
        given:
        def first = registered()
        def second = registered(model: model(identity: identity('sail', 'second')))
        def selected = provider()
        def unselected = provider([OTHER]) { throw new AssertionError('Unselected provider compiled') }
        def providers = [unselected, selected]
        def registrations = [first, second]

        when:
        def result = ProtocolCompiler.compile(providers, registrations, BOUNDS)
        providers.clear()
        registrations.clear()

        then:
        verifyAll {
            selected.compiled.collect { it.model().identity() } == [first.model().identity(), second.model().identity()]
            unselected.compiled.isEmpty()
            result.plans().collect { it.model().identity() } == [first.model().identity(), second.model().identity()]
            result.namingLimits().limit(NAMING_RULE) == 64
        }
    }

    def "refuses #scenario protocol advertisements before invoking any provider"(String scenario, List<List> advertisements, String message, RefusalRule rule, String subject) {
        given:
        def registration = registered()
        def providers = advertisements.collect { provider(it) }


        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile(providers, [registration], BOUNDS)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            providers.every { it.compiled.isEmpty() }
        }
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        scenario                   | advertisements                           || message | rule | subject
        'duplicate within one'     | [[PROTOCOL, PROTOCOL]]                    || 'Protocol identifiers must be unique' | RefusalRule.DUPLICATE | 'protocol identifiers'
        'duplicate across two'     | [[PROTOCOL], [PROTOCOL]]                  || 'Protocol identifiers must be unique' | RefusalRule.DUPLICATE | 'protocol identifiers'
        'unsupported registration' | [[OTHER]]                                 || 'Protocol identifier is unsupported' | RefusalRule.CONSTRAINT | 'protocol identifier'
        'polluted raw list'         | [[PROTOCOL, 'foreign-protocol-element']] || 'Protocol identifiers must be typed' | RefusalRule.CONSTRAINT | 'protocol identifiers'
    }

    def "refuses foreign values in the #collection list before any compilation"(CollectionKind collection, String message, String subject) {
        given:
        def selected = provider()
        def supplied = registered()
        def providers = collection == CollectionKind.PROVIDERS ? [selected, 'foreign-value'] : [selected]
        def registrations = collection == CollectionKind.REGISTRATIONS ? [supplied, 'foreign-value'] : [supplied]

        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile(providers, registrations, BOUNDS)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == message
            selected.compiled.isEmpty()
        }
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), subject)

        cleanup:
        log?.close()

        where:
        collection                   || message                                   | subject
        CollectionKind.PROVIDERS      || 'Providers must implement the protocol SPI' | 'providers'
        CollectionKind.REGISTRATIONS  || 'Registrations must be typed'              | 'registrations'
    }


    def "refuses conflicting naming limits on a later registration"() {
        given:
        def first = registered()
        def second = registered(model: model(identity: identity('sail', 'second')))
        def selected = provider([PROTOCOL]) { plan(it, [nameLimit: it.is(first) ? 64 : 65]) }


        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [first, second], BOUNDS)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Tool naming limits conflict for one rule'
            selected.compiled.collect { it.model().identity() } == [first.model().identity(), second.model().identity()]
        }
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'tool naming limits')

        cleanup:
        log?.close()

    }

    def "accepts #collection at its #cap item bound"() {
        given:
        def bounds = profile
        def protocols = [PROTOCOL] + (1..<cap).collect { new ProtocolId('advertised-' + it) }
        def selected = provider(collection == CollectionKind.PROTOCOLS ? protocols : [PROTOCOL])
        def providers = [selected] + (collection == CollectionKind.PROVIDERS
            ? (1..<cap).collect { provider([new ProtocolId('provider-' + it)]) } : [])
        def registrations = collection == CollectionKind.REGISTRATIONS
            ? (0..<cap).collect { registered(model: model(identity: identity('kite-' + it, 'original'))) }
            : [registered()]

        when:
        def result = ProtocolCompiler.compile(providers, registrations, bounds)

        then:
        verifyAll {
            result.plans().size() == registrations.size()
            selected.compiled.size() == registrations.size()
            selected.compiled.first().model().identity() == registrations.first().model().identity()
            selected.compiled.last().model().identity() == registrations.last().model().identity()
            result.namingLimits().limit(NAMING_RULE) == 64
        }

        where:
        collection             | profile   | cap
        CollectionKind.PROVIDERS | BOUNDS       | BOUNDS.items()
        CollectionKind.PROVIDERS | withItems(2) | 2
        CollectionKind.PROVIDERS | withItems(BOUNDS.items() + 1) | BOUNDS.items() + 1
        CollectionKind.PROTOCOLS | BOUNDS       | BOUNDS.items()
        CollectionKind.PROTOCOLS | withItems(2) | 2
        CollectionKind.PROTOCOLS | withItems(BOUNDS.items() + 1) | BOUNDS.items() + 1
        CollectionKind.REGISTRATIONS | BOUNDS       | BOUNDS.items()
        CollectionKind.REGISTRATIONS | withItems(2) | 2
        CollectionKind.REGISTRATIONS | withItems(BOUNDS.items() + 1) | BOUNDS.items() + 1
    }

    def "refuses oversized #collection at #cap plus one before traversing it"() {
        given:
        def bounds = profile
        def unreadable = TraversalGuardedInputs.unreadableList(cap + 1)
        def selected = provider(collection == CollectionKind.PROTOCOLS ? unreadable : [PROTOCOL])
        def providers = collection == CollectionKind.PROVIDERS ? unreadable : [selected]
        def registrations = collection == CollectionKind.REGISTRATIONS ? unreadable : [registered()]


        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile(providers, registrations, bounds)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Collection exceeds the construction item limit'
            collection == CollectionKind.PROVIDERS || selected.compiled.isEmpty()
        }
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), collection.subject)

        cleanup:
        log?.close()

        where:
        [collection, profile] << [CollectionKind.values().toList(),
            [withItems(2), BOUNDS, withItems(BOUNDS.items() + 1)]].combinations()
        cap = profile.items()
    }
    def "refuses a provider that returns no compiled plan"() {
        given:
        def supplied = registered()
        def selected = provider([PROTOCOL]) { null }
        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], BOUNDS)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Compiled protocol plan is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'compiled protocol plan')
        selected.compiled.collect { it.model().identity() } == [supplied.model().identity()]

        cleanup:
        log?.close()
    }

    def "refuses a provider name limit below the complete fallback length during compilation"() {
        given:
        def supplied = registered()
        def selected = provider([PROTOCOL]) { plan(it, [nameLimit: 56]) }
        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], BOUNDS)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Tool name limit must fit the complete fallback name'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'tool name limit')
        selected.compiled.collect { it.model().identity() } == [supplied.model().identity()]

        cleanup:
        log?.close()
    }

    private enum CollectionKind {
        PROVIDERS('providers'), PROTOCOLS('protocol identifiers'), REGISTRATIONS('registrations')

        final String subject

        CollectionKind(String subject) {
            this.subject = subject
        }
    }
}
