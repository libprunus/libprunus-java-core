package org.libprunus.ai.credential

import static org.libprunus.ai.identity.fixture.IdentityTestData.destination
import static org.libprunus.ai.routing.fixture.RoutingTestData.endpointBuilder

import org.libprunus.ai.identity.AccountId
import org.libprunus.ai.identity.CredentialSourceId
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.identity.ReceiverId
import org.libprunus.core.credential.CredentialSource
import spock.lang.Specification

class CredentialRenderingIntegrationSpec extends Specification {

    def "#scenario renders only its safe classification directly and inside a container"() {
        given:
        def data = credentialValues()
        def value = scenario.input(data.values)

        when:
        def text = value.toString()
        def nested = Objects.toString(Map.of('value', value))
        def leaked = data.markers.any { marker -> text.contains(marker) || nested.contains(marker) }
        def markerMatched = scenario.marker(value) == expectedMarker
        def markersPresent = !data.markers.isEmpty() && data.markers.every { !it.isEmpty() }

        then:
        verifyAll {
            markerMatched
            markersPresent
            !leaked
            text == classification
            nested == "{value=${classification}}".toString()
        }

        where:
        scenario || classification | expectedMarker
        Scenario.SOURCE || 'CredentialSourceId' | 'sample-source-marker'
        Scenario.BINDING || 'CredentialBinding' | 'sample-model-marker'
        Scenario.USE || 'Use[purpose=MODEL, binding=CredentialBinding]' | 'sample-model-marker'
        Scenario.ENDPOINT || 'EndpointRegistration' | 'sample-source-marker'
    }

    private static Map credentialValues() {
        def target = destination([
            endpoint: new EndpointId('sample-endpoint-marker'),
            receiver: new ReceiverId('sample-receiver-marker'),
            account: new AccountId('sample-account-marker')
        ])
        def source = new CredentialSourceId('sample-source-marker')
        def binding = CredentialSource.Binding.model('sample-model-marker')
        def endpoint = endpointBuilder(destination: target, credentialSource: source).build()
        [
            values: [
                source: source,
                binding: binding,
                use: new CredentialSource.Use(CredentialSource.Purpose.MODEL, binding),
                endpoint: endpoint
            ],
            markers: [
                target.endpoint().text(), target.receiver().text(), target.account().text(),
                source.text(), binding.recipient()
            ]
        ]
    }

    private enum Scenario {
        SOURCE, BINDING, USE, ENDPOINT

        Object input(Map values) {
            switch (this) {
                case SOURCE: return values.source
                case BINDING: return values.binding
                case USE: return values.use
                case ENDPOINT: return values.endpoint
            }
            throw new AssertionError(this)
        }

        String marker(Object value) {
            switch (this) {
                case SOURCE: return value.text()
                case BINDING: return value.recipient()
                case USE: return value.binding().recipient()
                case ENDPOINT: return value.credentialSource().orElseThrow().text()
            }
            throw new AssertionError(this)
        }
    }
}
