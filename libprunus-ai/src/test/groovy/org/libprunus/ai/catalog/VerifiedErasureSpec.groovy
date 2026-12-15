package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.catalog.fixture.CatalogTestData.destination

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class VerifiedErasureSpec extends Specification {
    private static final int DEFAULT_ERASURE_BYTES = 16_384
    private static final ErasureMethodId METHOD = new ErasureMethodId('kite-erasure')

    def "refuses a missing #subject"() {
        given:
        def log = new RefusalLogCapture()

        when:
        VerifiedErasure.of(method, target, route, evidence, ConstructionBounds.PROFILE)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        method | target                      | route  | evidence               || subject               | message
        null   | destination('kite-account') | SINGLE | [1] as byte[] || 'erasure method'      | 'Erasure method is required'
        METHOD | null                        | SINGLE | [1] as byte[] || 'erasure destination' | 'Erasure destination is required'
        METHOD | destination('kite-account') | null   | [1] as byte[] || 'erasure route'       | 'Erasure route is required'
        METHOD | destination('kite-account') | SINGLE | null                   || 'erasure evidence'    | 'Erasure evidence is required'
    }

    def "retains evidence at its #cap byte allowance independently of the slot evidence allowance"() {
        given:
        byte[] evidence = new byte[cap]
        evidence[cap - 1] = 7
        def expected = Bytes.copyOf(evidence)

        when:
        def proof = VerifiedErasure.of(METHOD, destination('kite-account'), SINGLE, evidence, bounds)
        evidence[cap - 1] = 9

        then:
        proof.evidence() == expected

        where:
        cap                       | bounds
        DEFAULT_ERASURE_BYTES     | ConstructionBounds.builder().exclusiveEvidenceBytes(1).build()
        2                         | ConstructionBounds.builder().erasureEvidenceBytes(2).build()
        DEFAULT_ERASURE_BYTES + 1 | ConstructionBounds.builder().erasureEvidenceBytes(DEFAULT_ERASURE_BYTES + 1).build()
    }

    def "refuses the first byte beyond the #cap byte erasure evidence allowance"() {
        given:
        byte[] evidence = new byte[cap + 1]
        def log = new RefusalLogCapture()

        when:
        VerifiedErasure.of(METHOD, destination('kite-account'), SINGLE, evidence, bounds)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Erasure evidence exceeds the byte limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'erasure evidence')

        cleanup:
        log?.close()

        where:
        cap                       | bounds
        DEFAULT_ERASURE_BYTES     | ConstructionBounds.PROFILE
        2                         | ConstructionBounds.builder().erasureEvidenceBytes(2).build()
        DEFAULT_ERASURE_BYTES + 1 | ConstructionBounds.builder().erasureEvidenceBytes(DEFAULT_ERASURE_BYTES + 1).build()
    }
}
