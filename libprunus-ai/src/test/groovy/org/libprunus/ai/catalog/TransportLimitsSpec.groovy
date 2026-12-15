package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.receptionBuilder

import spock.lang.Specification

class TransportLimitsSpec extends Specification {
    def "using just an encoded request limit applies the reception defaults"() {
        given:
        long requestBytes = 128L

        when:
        def transport = new TransportLimits(requestBytes, ReceptionLimits.builder().build())

        then:
        transport.encodedRequestBytes() == requestBytes
        with(transport.reception()) {
            wireBytes() == 201_392_128L
            decodedBytes() == 201_392_128L
            records() == 1_024
            recordBytes() == 8_388_608
            jsonDepth() == 1_000
            observationBytes() == 16_384
            bodyIdle() == java.time.Duration.ofSeconds(10)
        }
    }

    def "retains the positive encoded-request limit and the reception limits"() {
        given:
        def reception = receptionBuilder().build()

        when:
        def transport = new TransportLimits(bytes, reception)

        then:
        verifyAll {
            transport.encodedRequestBytes() == bytes
            transport.reception().wireBytes() == reception.wireBytes()
            transport.reception().decodedBytes() == reception.decodedBytes()
            transport.reception().records() == reception.records()
            transport.reception().recordBytes() == reception.recordBytes()
            transport.reception().jsonDepth() == reception.jsonDepth()
            transport.reception().observationBytes() == reception.observationBytes()
            transport.reception().bodyIdle() == reception.bodyIdle()
        }

        where:
        bytes << [1L, Long.MAX_VALUE]
    }

    def "rejects a nonpositive encoded-request limit"() {
        given:
        def reception = receptionBuilder().build()

        when:
        new TransportLimits(bytes, reception)

        then:
        def refusal = thrown(exception)
        refusal.message == 'Encoded request bytes must be positive'

        where:
        bytes || exception
        0L    || IllegalArgumentException
        -1L   || IllegalArgumentException
    }
}
