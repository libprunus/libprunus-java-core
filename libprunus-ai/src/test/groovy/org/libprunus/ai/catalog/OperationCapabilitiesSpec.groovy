package org.libprunus.ai.catalog

import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class OperationCapabilitiesSpec extends Specification {
    def "takes a snapshot of both the operation map and each delivery set"() {
        given:
        def deliveries = [Delivery.SINGLE] as Set
        def allowed = [(Operation.GENERATE): deliveries]

        when:
        def capabilities = new OperationCapabilities(allowed)
        deliveries.add(Delivery.BATCH)
        allowed.clear()

        then:
        capabilities.allowed() == [(Operation.GENERATE): Set.of(Delivery.SINGLE)]
    }

    def "refuses #invalid in operation capabilities"() {
        given:
        def log = new RefusalLogCapture()

        when:
        new OperationCapabilities(allowed)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        invalid           | allowed                                       || subject              | message
        'the missing map' | null                                          || 'allowed operations' | 'Allowed operations are required'
        'a missing key'   | [(null): Set.of(Delivery.SINGLE)]             || 'operation'          | 'Operation is required'
        'missing values'  | [(Operation.GENERATE): null]                 || 'deliveries'         | 'Deliveries are required'
    }

    def "an unsupported operation has no delivery entries"() {
        when:
        def capabilities = new OperationCapabilities(allowed)

        then:
        capabilities.allowed() == allowed
        capabilities.allowed().getOrDefault(Operation.GENERATE, Set.of()).isEmpty()

        where:
        allowed << [Map.of(), Map.of(Operation.GENERATE, Set.of())]
    }
}
