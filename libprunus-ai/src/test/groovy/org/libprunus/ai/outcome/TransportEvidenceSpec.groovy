package org.libprunus.ai.outcome

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE_NUMBER
import static org.libprunus.ai.outcome.RetryAfterKind.*

import java.time.Duration
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class TransportEvidenceSpec extends Specification {

    def "transport derives checked #kind from typed retry evidence"() {
        when:
        def transport = TransportEvidence.builder().retryAfter(retryAfter).build()

        then:
        transport.retryAfter() == Optional.of(kind)
        transport.status().isEmpty()

        where:
        retryAfter                            || kind
        new RetryAfter.Valid(Duration.ZERO)   || VALID
        new RetryAfter.Missing()              || MISSING
        new RetryAfter.Invalid()              || INVALID
    }

    def "unchecked retry-after remains absent even when other transport facts are present"() {
        when:
        def transport = TransportEvidence.builder().status(503).providerCode('unavailable').build()

        then:
        verifyAll {
            transport.retryAfter().isEmpty()
            transport.status() == Optional.of(503)
            transport.providerCode() == Optional.of('unavailable')
            transport.problems().isEmpty()
        }
    }

    def "accepts and retains the inclusive HTTP status endpoint #status"() {
        when:
        def transport = TransportEvidence.builder().status(status).build()

        then:
        transport.status() == Optional.of(status)

        where:
        status << [100, 599]
    }

    def "transport refuses #status with one sanitized DEBUG event and retains its valid status"() {
        given:
        def builder = TransportEvidence.builder().status(429).providerCode(PROBE)
        def log = new RefusalLogCapture(TransportEvidence.packageName)

        when:
        builder.status(status)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid HTTP response status'
        def retained = builder.build()
        retained.status() == Optional.of(429)
        retained.providerCode() == Optional.of(PROBE)
        log.assertRefusal(RefusalRule.RANGE.label(), 'http response status', PROBE_NUMBER.toString())

        cleanup:
        log?.close()

        where:
        status << [-PROBE_NUMBER, 99, 600, PROBE_NUMBER]
    }

    def "a missing provider code uses its caller subject and preserves the accepted code"() {
        given:
        def builder = TransportEvidence.builder().status(503).providerCode(PROBE)
        def log = new RefusalLogCapture(TransportEvidence.packageName)

        when:
        builder.providerCode(null)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Provider code is required'
        builder.build().providerCode() == Optional.of(PROBE)
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'provider code')

        cleanup:
        log?.close()
    }

    def "transport evidence equality compares #scenario by value"() {
        given:
        def original = TransportEvidence.builder().build()
        def compared = changes?.with { row -> comparisonEvidence(row) }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        scenario | changes || equal
        'independent equivalent' | [:] || true
        'status' | [status: 200] || false
        'provider code' | [providerCode: 'queued'] || false
        'problems' | [problems: Set.of(ObservationProblem.RECEIVE_LIMIT)] || false
        'retry after' | [retryAfter: new RetryAfter.Invalid()] || false
        'null' | null || false
    }

    private static TransportEvidence comparisonEvidence(Map changes) {
        def builder = TransportEvidence.builder()
        changes.each { field, value -> builder."$field"(value) }
        builder.build()
    }
}
