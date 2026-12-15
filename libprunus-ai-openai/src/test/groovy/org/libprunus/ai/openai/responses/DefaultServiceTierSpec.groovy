package org.libprunus.ai.openai.responses

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.openai.responses.ResponsesData.scenario

import groovy.json.JsonSlurper
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.ReceiverId
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.protocol.ProtocolProvider
import org.libprunus.ai.protocol.SingleCallProjection.Encoding
import org.libprunus.ai.request.NamedValue
import org.libprunus.ai.request.RequestAnnotation
import org.libprunus.json.JsonString
import spock.lang.Specification

class DefaultServiceTierSpec extends Specification {
    private static Map selectedStream(RequestAnnotation annotation = RequestAnnotation.EMPTY) {
        scenario([delivery: Delivery.STREAM, annotation: annotation]) { registration, operation ->
            OpenAi.protocolsWithDefaultServiceTier(registration.model(), registration.endpoint().destination(), operation)
        }
    }

    def 'the selected cloud stream writes one default service tier on create and none on its count projection'() {
        given:
        def selected = selectedStream()
        def projection = selected.input.plan().projection(selected.operation)

        when:
        def create = projection.encode(selected.input, selected.budget)

        then:
        create instanceof Encoding.Encoded
        def count = projection.projectCount(create)
        count instanceof Encoding.Encoded
        def raw = new String(create.request().body().toArray(), UTF_8)
        def generation = new JsonSlurper().parseText(raw)
        def counted = new JsonSlurper().parse(count.request().body().toArray())
        verifyAll {
            create.request().path() == '/v1/responses'
            generation.stream == true
            raw.count('"service_tier"') == 1
            generation.service_tier == 'default'
            count.request().path() == '/v1/responses/input_tokens'
            !counted.containsKey('service_tier')
            counted.model == generation.model
            !generation.input.empty
            counted.input.size() == generation.input.size()
            counted.input == generation.input
        }
    }

    def 'the ordinary public provider leaves the same cloud stream without a service tier'() {
        given:
        def ordinary = scenario([delivery: Delivery.STREAM]) { registration, operation -> OpenAi.protocols() }
        def projection = ordinary.input.plan().projection(ordinary.operation)

        when:
        def encoded = projection.encode(ordinary.input, ordinary.budget)

        then:
        encoded instanceof Encoding.Encoded
        def body = new JsonSlurper().parse(encoded.request().body().toArray())
        verifyAll {
            body.stream == true
            !body.containsKey('service_tier')
        }
    }

    def 'the factory accepts an alternative receiver on the endpoint but compilation refuses the actual receiver'() {
        given:
        ProtocolProvider selected = null
        Map compiled = null

        when:
        compiled = scenario([delivery: Delivery.STREAM]) { registration, operation ->
            def actual = registration.endpoint().destination()
            def other = new DestinationBinding(actual.endpoint(), new ReceiverId('alternate'), actual.account())
            selected = OpenAi.protocolsWithDefaultServiceTier(registration.model(), other, operation)
            selected
        }

        then:
        def refusal = thrown(ProtocolProvider.ConfigurationRefusal)
        verifyAll {
            selected != null
            refusal.reason() == ProtocolProvider.ConfigurationRefusal.Reason.PROTOCOL
            compiled == null
        }
    }

    def 'the factory refuses a registered single delivery route before returning a provider'() {
        given:
        ProtocolProvider selected = null

        when:
        scenario([delivery: Delivery.SINGLE]) { registration, operation ->
            selected = OpenAi.protocolsWithDefaultServiceTier(registration.model(), registration.endpoint().destination(), operation)
            selected
        }

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Unsupported Responses service tier route'
            selected == null
        }
    }

    def 'a selected stream refuses a duplicate service tier annotation even when it also requests default'() {
        given:
        def annotation = new RequestAnnotation([], [new NamedValue('service_tier', new JsonString('default'))])
        def selected = selectedStream(annotation)
        def projection = selected.input.plan().projection(selected.operation)

        when:
        def encoded = projection.encode(selected.input, selected.budget)

        then:
        encoded instanceof Encoding.Unsupported
    }
}
