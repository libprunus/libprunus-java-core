package org.libprunus.ai.protocol

import static org.libprunus.ai.protocol.fixture.ProtocolTestData.*

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.ProtocolId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class ProtocolRefusalLoggingIntegrationSpec extends Specification {
    def "scrubs provider failure messages causes and suppressed exceptions from the compilation refusal"() {
        given:
        String[] probes = ['fixture-provider-message', 'fixture-nested-cause', 'fixture-suppressed-message']
        def rawFailure = new IllegalStateException(probes[0], new IllegalArgumentException(probes[1]))
        rawFailure.addSuppressed(new IllegalArgumentException(probes[2]))
        def supplied = registered()
        def selected = provider([PROTOCOL]) { throw rawFailure }
        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], ConstructionBounds.PROFILE)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            selected.compiled.collect { it.model().identity() } == [supplied.model().identity()]
            failure.cause == null
            failure.suppressed.length == 0
            failure.message == 'Protocol compilation failed'
            probes.every { !failure.message.contains(it) }
            log.assertRefusal(RefusalRule.FAILED.label(), 'protocol compilation', probes)
        }

        cleanup:
        log?.close()
    }

    def "logs duplicate protocol registration once with a fixed subject and no supplied identifier"() {
        given:
        def probe = 'fixture-duplicate-protocol'
        def id = new ProtocolId(probe)
        def first = provider([id])
        def second = provider([id])
        def supplied = registered(model: model(protocol: id))
        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([first, second], [supplied], ConstructionBounds.PROFILE)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            first.compiled.isEmpty()
            second.compiled.isEmpty()
            failure.cause == null
            failure.suppressed.length == 0
            failure.message == 'Protocol identifiers must be unique'
            !failure.message.contains(probe)
            log.assertRefusal(RefusalRule.DUPLICATE.label(), 'protocol identifiers', probe)
        }

        cleanup:
        log?.close()
    }
    def "scrubs a provider advertisement failure before invoking compilation"() {
        given:
        String probe = 'advertisement-private-data'
        def calls = []
        def raw = new IllegalStateException(probe, new IllegalArgumentException(probe))
        raw.addSuppressed(new IllegalArgumentException(probe))
        def selected = [
            protocols: { throw raw },
            compile: { ProtocolRegistration registration -> calls.add(registration.model().identity()); null }
        ] as ProtocolProvider
        def supplied = registered()
        def log = new RefusalLogCapture()

        when:
        ProtocolCompiler.compile([selected], [supplied], ConstructionBounds.PROFILE)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Protocol compilation failed'
        failure.cause == null
        failure.suppressed.length == 0
        calls.isEmpty()
        log.assertRefusal(RefusalRule.FAILED.label(), 'protocol compilation', probe)

        cleanup:
        log?.close()
    }

}
