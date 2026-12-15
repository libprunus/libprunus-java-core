package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.InputTokenCountCalls.COUNT_PATH
import static org.libprunus.ai.openai.responses.fixture.InputTokenCountCalls.CREATE_PATH
import static org.libprunus.ai.openai.responses.fixture.InputTokenCountCalls.countOf
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.tool
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.DELIVERIES

import org.libprunus.ai.catalog.MediaKind
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.LocalResponsesHarness
import org.libprunus.ai.openai.responses.fixture.MediaSamples
import org.libprunus.ai.openai.responses.fixture.ResponsesFixtures
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.HandoffBasis
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.outcome.InputTokenCountOutcome
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.json.JsonNumber
import org.libprunus.json.JsonObject
import spock.lang.Specification

class InputTokenCountIntegrationSpec extends Specification {
    private static final long COUNTED = 123L
    private static final long LOCALLY_COUNTED = 321L

    private final List<AutoCloseable> hosts = []

    def cleanup() {
        Throwable failure = null
        for (host in hosts.reverse()) {
            try {
                host.close()
            } catch (Throwable closing) {
                if (failure == null) {
                    failure = closing
                } else {
                    failure.addSuppressed(closing)
                }
            }
        }
        if (failure != null) {
            throw failure
        }
    }

    private CloudResponsesHarness open(Map options = [:]) {
        def host = new CloudResponsesHarness(options)
        hosts << host
        host
    }

    private static completion(Delivery delivery) {
        ResponsesPeerReplies.completed(delivery, ResponsesPeerReplies.envelope(ResponsesFixtures.json([:]) as JsonObject))
    }

    def 'counting #scenario on #delivery posts the projected count and then the unchanged generation, as two exchanges on one destination'() {
        given:
        def host = open([delivery: delivery] + options)
        host.script.then(ResponsesPeerReplies.inputTokens(COUNTED)).then(completion(delivery))
        def call = host.prepared(options).call()
        def frozenBody = call.request().body()
        def frozenHeaders = call.request().headers()
        def expectedCount = ResponsesData.expectedCountBody(frozenBody)
        def preparedCount = host.client().prepareInputTokenCount(call)

        when:
        def counted = countOf(host.client(), call)
        def sent = host.send(call)

        then:
        def requests = host.peer.requests()
        verifyAll {
            counted.outcome() == new InputTokenCountOutcome.Counted(new JsonNumber(COUNTED.toString()))
            sent.outcome() instanceof CallOutcome.Answered
            requests*.method() == ['POST', 'POST']
            requests*.path() == [COUNT_PATH, CREATE_PATH]
            preparedCount.body() == expectedCount
            requests*.body() == [expectedCount, frozenBody]
            frozenBody.size() > 0
            !frozenHeaders.empty
            frozenHeaders.every { header -> requests[0].values(header.name()) == requests[1].values(header.name()) }
            counted.path() == Optional.of(COUNT_PATH)
            counted.destination() == ResponsesFixtures.DESTINATION
            counted.exchange() != sent.exchange()
            counted.handoff() instanceof HandoffEvidence.Proven
            counted.handoff().exchange() == counted.exchange()
            counted.handoff().basis() == HandoffBasis.TRUSTED_RESPONSE
            sent.handoff() instanceof HandoffEvidence.Proven
            sent.handoff().exchange() == sent.exchange()
        }

        where:
        [delivery, scenario, options] << scenarioRows()
    }

    private static List scenarioRows() {
        def scenarios = [
            ['a plain text request', [:]],
            ['a stored response', [store: true]],
            ['an unstored response', [store: false]],
            ['an offered function', [offer: new ToolOffer.Offered([tool()], ToolSelectionMode.SINGLE)]],
            ['an inline image', [mediaKinds: [MediaKind.PNG], media: [MediaSamples.media('image/png', MediaSamples.PNG_HEADER)]]]]
        def rows = []
        for (delivery in DELIVERIES) {
            for (scenario in scenarios) {
                rows << [delivery, scenario[0], scenario[1]]
            }
        }
        rows
    }

    def 'a count alone issues exactly one count request and no generation request'() {
        given:
        def host = open()
        host.script.then(ResponsesPeerReplies.inputTokens(COUNTED))
        def call = host.prepared().call()

        when:
        def result = countOf(host.client(), call)

        then:
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.Counted
            host.peer.requests()*.path() == [COUNT_PATH]
            !host.peer.requests()*.path().contains(CREATE_PATH)
        }
    }

    def 'counting the same call twice is two exchanges and two count requests, and the call can still be sent once'() {
        given:
        def host = open()
        host.script.then(ResponsesPeerReplies.inputTokens(COUNTED)).then(ResponsesPeerReplies.inputTokens(COUNTED + 1))
            .then(completion(Delivery.SINGLE))
        def call = host.prepared().call()

        when:
        def first = countOf(host.client(), call)
        def second = countOf(host.client(), call)
        def sent = host.send(call)

        then:
        verifyAll {
            first.outcome() == new InputTokenCountOutcome.Counted(new JsonNumber('123'))
            second.outcome() == new InputTokenCountOutcome.Counted(new JsonNumber('124'))
            first.exchange() != second.exchange()
            first.exchange() != sent.exchange()
            second.exchange() != sent.exchange()
            sent.outcome() instanceof CallOutcome.Answered
            host.peer.requests()*.path() == [COUNT_PATH, COUNT_PATH, CREATE_PATH]
        }
    }

    def 'a call counted before it is sent is sent once and then refused a second send without a new request'() {
        given:
        def host = open()
        host.script.then(ResponsesPeerReplies.inputTokens(COUNTED)).then(completion(Delivery.SINGLE))
        def call = host.prepared().call()
        countOf(host.client(), call)

        when:
        def first = host.send(call)
        def second = host.send(call)

        then:
        verifyAll {
            first.outcome() instanceof CallOutcome.Answered
            second.outcome() == new CallOutcome.StoppedBeforeHandoff(HandoffStopReason.ADMISSION)
            second.handoff() instanceof HandoffEvidence.Unproven
            host.peer.requests()*.path() == [COUNT_PATH, CREATE_PATH]
        }
    }

    def 'a call that is only prepared and sent issues no count request'() {
        given:
        def host = open()
        host.script.then(completion(Delivery.SINGLE))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            host.peer.requests()*.path() == [CREATE_PATH]
            !host.peer.requests()*.path().contains(COUNT_PATH)
        }
    }

    def 'a llama-cpp-responses route counts at the origin its registration names and the count is attributed to its destination'() {
        given:
        def local = new LocalResponsesHarness()
        hosts << local
        local.script.then(ResponsesPeerReplies.inputTokens(LOCALLY_COUNTED))
        def call = local.prepared().call()

        when:
        def result = countOf(local.client(), call)

        then:
        verifyAll {
            result.outcome() == new InputTokenCountOutcome.Counted(new JsonNumber('321'))
            result.path() == Optional.of(COUNT_PATH)
            result.destination() == ResponsesFixtures.DESTINATION
            local.peer.requests()*.method() == ['POST']
            local.peer.requests()*.path() == [COUNT_PATH]
            local.peer.requests()*.body() == [call.request().body()]
        }
    }

    def 'a llama-cpp-responses route sends its generation to the registered origin and leaves the call unclaimed by a count'() {
        given:
        def local = new LocalResponsesHarness()
        hosts << local
        local.script.then(ResponsesPeerReplies.inputTokens(LOCALLY_COUNTED)).then(completion(Delivery.SINGLE))
        def prepared = local.prepared()
        countOf(local.client(), prepared.call())

        when:
        def sent = local.send(prepared)

        then:
        verifyAll {
            sent.outcome() instanceof CallOutcome.Answered
            local.peer.requests()*.path() == [COUNT_PATH, CREATE_PATH]
        }
    }

    def 'a call frozen for the local origin is refused by the cloud client without reaching either origin'() {
        given:
        def local = new LocalResponsesHarness()
        hosts << local
        def cloud = open()
        def call = local.prepared().call()

        when:
        countOf(cloud.client(), call)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Frozen call belongs to another client'
            local.peer.connectionCount() == 0
            cloud.peer.connectionCount() == 0
        }
    }
}
