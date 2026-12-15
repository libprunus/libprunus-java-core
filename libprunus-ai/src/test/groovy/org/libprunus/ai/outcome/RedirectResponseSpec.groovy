package org.libprunus.ai.outcome

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.wire.fixture.WireTestData.bytes

import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class RedirectResponseSpec extends Specification {
    private enum Fact { SAME, EXCHANGE, STATUS, HEADERS, BODY, EVIDENCE }

    def "redirected outcome retains the original exchange status evidence ordered duplicate headers and bytes"() {
        given:
        def log = new RefusalLogCapture(CallOutcome.packageName)
        def exchange = new ExchangeId('exchange-original')
        def reception = ReceptionLimits.builder().build()
        def headers = ReceivedHeaders.builder(reception)
            .accept('Location', 'https://example.invalid/next')
            .accept('Link', '<https://example.invalid/a>; rel=related')
            .accept('link', '<https://example.invalid/b>; rel=related').build()
        def body = Bytes.copyOf([0, -1, 10] as byte[])
        def evidence = TransportEvidence.builder().status(307).build()

        when:
        def response = new RedirectResponse(exchange, 307, headers, body, evidence, reception)
        def outcome = new CallOutcome.Redirected(response)

        then:
        outcome.response().is(response)
        response.exchange() == exchange
        response.status() == 307
        response.headers().collect { [it.name(), it.value()] } == [
            ['Location', 'https://example.invalid/next'],
            ['Link', '<https://example.invalid/a>; rel=related'],
            ['link', '<https://example.invalid/b>; rel=related']
        ]
        response.body() == body
        response.evidence().is(evidence)
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "redirects retain the inclusive #status status and its matching evidence"() {
        given:
        def evidence = TransportEvidence.builder().status(status).build()

        when:
        def redirect = new RedirectResponse(probeExchange(), status, receivedHeaders(probeHeaders()), bytes(PROBE), evidence, ReceptionLimits.builder().build())

        then:
        redirect.status() == status
        redirect.evidence().status() == Optional.of(status)

        where:
        status << [300, 399]
    }

    def "redirect response refuses #scenario with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(CallOutcome.packageName)

        when:
        new RedirectResponse(exchange, status, receivedHeaders(headers), body, evidence, ReceptionLimits.builder().build())

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        scenario           | status | exchange          | headers           | body         | evidence     || subject             | rule                 | message
        'status below 3xx' | 299    | probeExchange()   | probeHeaders()    | bytes(PROBE) | probeEvidence() || 'redirect status' | RefusalRule.RANGE    | 'Redirect status must be in the 3xx range'
        'status above 3xx' | 400    | probeExchange()   | probeHeaders()    | bytes(PROBE) | probeEvidence() || 'redirect status' | RefusalRule.RANGE    | 'Redirect status must be in the 3xx range'
        'missing exchange' | 307    | null              | probeHeaders()    | bytes(PROBE) | probeEvidence() || 'redirect exchange' | RefusalRule.REQUIRED | 'Redirect exchange is required'
        'missing headers'  | 307    | probeExchange()   | null              | bytes(PROBE) | probeEvidence() || 'redirect headers'  | RefusalRule.REQUIRED | 'Redirect headers are required'
        'missing body'     | 307    | probeExchange()   | probeHeaders()    | null         | probeEvidence() || 'redirect body'   | RefusalRule.REQUIRED | 'Redirect body is required'
        'missing evidence' | 307    | probeExchange()   | probeHeaders()    | bytes(PROBE) | null           || 'redirect evidence' | RefusalRule.REQUIRED | 'Redirect evidence is required'
    }

    def "redirect retains an absent status in otherwise valid transport evidence"() {
        given:
        def evidence = probeEvidence()
        def reception = ReceptionLimits.builder().recordBytes(PROBE.length()).headerCount(1).build()

        when:
        def response = new RedirectResponse(probeExchange(), 307, receivedHeaders(probeHeaders()), bytes(PROBE), evidence, reception)

        then:
        response.status() == 307
        response.headers().size() == 1
        response.body() == bytes(PROBE)
        response.evidence().status().isEmpty()
        response.evidence().providerCode() == Optional.of(PROBE)
    }

    def "redirect refuses #scenario at assembly"() {
        given:
        def reception = ReceptionLimits.builder().recordBytes(bodyLimit).headerCount(headerLimit).build()
        def log = new RefusalLogCapture(CallOutcome.packageName)

        when:
        new RedirectResponse(probeExchange(), 307, receivedHeaders(headers), bytes(PROBE),
            TransportEvidence.builder().status(evidenceStatus).build(), reception)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        scenario              | evidenceStatus | bodyLimit         | headerLimit | headers                         || rule                       | subject                 | message
        'contradictory status' | 308            | PROBE.length()    | 1           | probeHeaders()                  || RefusalRule.CONSISTENCY    | 'redirect status'       | 'Redirect status differs from transport evidence'
        'excess body byte'     | 307            | PROBE.length() - 1 | 1           | probeHeaders()                  || RefusalRule.LIMIT_EXCEEDED | 'redirect body'         | 'Redirect body exceeds the byte limit'
        'excess header field'  | 307            | PROBE.length()    | 1           | probeHeaders() + [['X-Test', 'v']] || RefusalRule.LIMIT_EXCEEDED | 'redirect header count' | 'Redirect header count exceeds the limit'
    }

    def 'a redirect identifies the original exchange and all retained response facts'() {
        given:
        def reception = ReceptionLimits.builder().build()
        def original = new RedirectResponse(probeExchange(), 307, receivedHeaders(probeHeaders()), bytes(PROBE), probeEvidence(), reception)
        def candidate = new RedirectResponse(
            changed == Fact.EXCHANGE ? new ExchangeId('neighbor') : probeExchange(),
            changed == Fact.STATUS ? 308 : 307,
            receivedHeaders(changed == Fact.HEADERS ? probeHeaders() + [['X-Evidence', 'neighbor']] : probeHeaders()),
            bytes(changed == Fact.BODY ? 'neighbor' : PROBE),
            changed == Fact.EVIDENCE ? TransportEvidence.builder().providerCode('neighbor').build() : probeEvidence(),
            reception)

        when:
        def matched = [original, candidate].toSet()

        then:
        verifyAll {
            original.equals(candidate) == (changed == Fact.SAME)
            candidate.equals(original) == (changed == Fact.SAME)
            matched.size() == (changed == Fact.SAME ? 1 : 2)
            !original.equals(null)
        }

        where:
        changed << Fact.values()
    }

    private static ExchangeId probeExchange() {
        new ExchangeId(PROBE)
    }

    private static List<List<String>> probeHeaders() {
        [['Location', 'https://example.invalid/' + PROBE]]
    }

    private static ReceivedHeaders receivedHeaders(List<List<String>> fields) {
        if (fields == null) {
            return null
        }
        def builder = ReceivedHeaders.builder(ReceptionLimits.builder().build())
        fields.each { name, value -> builder.accept(name, value) }
        builder.build()
    }

    private static TransportEvidence probeEvidence() {
        TransportEvidence.builder().providerCode(PROBE).build()
    }
}
