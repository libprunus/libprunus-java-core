package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.HttpTransportTestData.transportBounds
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import java.util.concurrent.atomic.AtomicInteger
import org.apache.hc.core5.http.nio.RequestChannel
import org.apache.hc.core5.http.protocol.HttpCoreContext
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.credential.HandoffUse
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.core.credential.CredentialSource
import org.libprunus.core.credential.CredentialSource.CredentialUseResult
import org.slf4j.LoggerFactory
import spock.lang.Isolated
import spock.lang.Specification

@Isolated
class BearerCredentialHandoffIntegrationSpec extends Specification {

    private static final String PREFIX = 'Bearer '

    private static final ConstructionBounds BOUNDS = ConstructionBounds.builder().headerFieldBytes(24).build()
    private static final int MATERIAL_CAP = BOUNDS.headerFieldBytes() - PREFIX.length()

    def "the Bearer value for #scenario carries the prefix and the material unchanged"() {
        given:
        def data = new HttpTransportTestData()
        char[] buffer = material.toCharArray()
        def assembly = openAssembly(data, data.publication(buffer))

        when:
        def header = preparedHeader(data, assembly, buffer)

        then:
        header == PREFIX + material

        cleanup:
        try {
            assembly?.close()
        } finally {
            data?.close()
        }

        where:
        scenario                                | material
        'material at the limit'                 | 'v' * MATERIAL_CAP
        'the first visible ASCII'               | '!'
        'the last visible ASCII'                | '~'
        'a non-visible first unit at the limit' | ' ' + 'v' * (MATERIAL_CAP - 1)
        'a non-ASCII unit'                      | 'tokén'
        'a space inside the material'           | 'tok en'
    }

    def "a Bearer handoff with #scenario material ends as #expected with #handoffCount handoffs and wiped material"() {
        given:
        def data = new HttpTransportTestData()
        char[] buffer = material.toCharArray()
        def authorizations = []
        int handoffs = 0
        CredentialUseResult loan
        CredentialSource source = { request, consumer ->
            loan = CredentialSource.lend(buffer, consumer)
        }
        def assembly = openAssembly(data, source)
        def logger = (Logger) LoggerFactory.getLogger('org.libprunus.ai.wire')
        def priorLevel = logger.level
        def events = new ListAppender<ILoggingEvent>()
        events.start()
        logger.addAppender(events)
        logger.level = Level.DEBUG

        when:
        HandoffUse.send(source, data.original().model(), { char[] materialBuffer ->
            authorizations << preparedHeader(data, assembly, materialBuffer)
            handoffs++
        })

        then:
        verifyAll {
            loan == expected
            authorizations == preparedHeaders
            handoffs == handoffCount
            Arrays.equals(buffer, new char[buffer.length])
            refusalCount == events.list.size()
        }
        if (refusalRule != null) {
            def event = events.list.first()
            verifyAll {
                event.level == Level.DEBUG
                event.message == 'Refused by {} ({})'
                event.argumentArray.toList() == [refusalRule.label(), 'credential header']
                event.throwableProxy == null
            }
        }

        cleanup:
        try {
            if (events != null) {
                logger.detachAppender(events)
                logger.level = priorLevel
                events.stop()
            }
        } finally {
            try {
                assembly?.close()
            } finally {
                data?.close()
            }
        }

        where:
        scenario      | material                 || expected                        | preparedHeaders                     | handoffCount | refusalRule                | refusalCount
        'empty'       | ''                       || CredentialUseResult.USED        | [PREFIX]                            | 1            | null                       | 0
        'embedded TAB'| 'tok\ten'                || CredentialUseResult.UNAVAILABLE | []                                  | 0            | RefusalRule.INVALID_SYNTAX | 1
        'oversized'   | 'v' * (MATERIAL_CAP + 1) || CredentialUseResult.USED        | [PREFIX + 'v' * (MATERIAL_CAP + 1)] | 1            | null                       | 0
        'exact-limit' | 'v' * MATERIAL_CAP       || CredentialUseResult.USED        | [PREFIX + 'v' * MATERIAL_CAP]       | 1            | null                       | 0
    }

    private static HttpClientAssembly openAssembly(HttpTransportTestData data, CredentialSource source) {
        HttpClientAssembly.open(data.configuration(
            registration: data.registration(credentials: true), credentials: source).build())
    }

    private static String preparedHeader(HttpTransportTestData data, HttpClientAssembly assembly, char[] buffer) {
        def bound = assembly.endpoint(data.destination)
        def producer = HttpRequestProducer.create(data.original().request(), bound,
            HttpRequestProducer.Method.FROZEN_REQUEST_METHOD)
        String header
        try {
            producer.prepareAuthorization(buffer)
            producer.sendRequest({ request, body, context ->
                header = request.getFirstHeader('Authorization').getValue()
            } as RequestChannel, new HttpCoreContext())
            return header
        } finally {
            producer.clearAuthorization()
        }
    }

    private enum HeaderBound {
        DEFAULT('default') {
            def builder() { transportBounds() }
        },
        CONFIGURED('configured') {
            def builder() { transportBounds().headerFieldBytes(768) }
        }

        private final String label

        HeaderBound(String label) {
            this.label = label
        }

        abstract builder()

        @Override
        String toString() { label }
    }

    private enum LoanScenario {
        ONE_BYTE_OVER('one byte over') {
            String material(bounds) { 'v' * (bounds.headerFieldBytes() - PREFIX.length() + 1) }
        },
        NON_VISIBLE_MATERIAL('with non-visible material') {
            String material(bounds) { 'contains\tcontrol' }
        }

        private final String label

        LoanScenario(String label) {
            this.label = label
        }

        abstract String material(bounds)

        @Override
        String toString() { label }
    }

    def "Bearer at the #profile field cap reaches the wire and clears the original loan buffer"() {
        given:
        def bounds = profile.builder().build()
        def expected = 'v' * (bounds.headerFieldBytes() - PREFIX.length())
        char[] loan = expected.toCharArray()
        def data = new HttpTransportTestData(bounds)
        def credentials = data.publication(loan)
        def sender = data.open(registration: data.registration(credentials: true), credentials: credentials)
        def original = data.original()
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        boolean exactAuthorization = data.peer.requests.first().values('Authorization') == [PREFIX + expected]
        boolean cleared = isCleared(loan)
        verifyAll {
            result instanceof TransportExchange.Received
            result.executeEntered()
            data.peer.requests.size() == 1
            exactAuthorization
            cleared
            data.borrowCount.get() == 1
        }

        cleanup:
        data?.close()

        where:
        profile << HeaderBound.values().toList()
    }

    def "a Bearer loan #scenario under the #profile bound is cleared and only control characters prevent dispatch"() {
        given:
        def bounds = profile.builder().build()
        def material = scenario.material(bounds)
        char[] loan = material.toCharArray()
        def data = new HttpTransportTestData(bounds)
        def credentials = data.publication(loan)
        def sender = data.open(registration: data.registration(credentials: true), credentials: credentials)
        def original = data.original()
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original)
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        boolean cleared = isCleared(loan)
        if (scenario == LoanScenario.NON_VISIBLE_MATERIAL) {
            verifyAll {
                result instanceof TransportExchange.StoppedBeforeHandoff
                result.reason() == HandoffStopReason.CREDENTIALS
                result.handoff() instanceof HandoffEvidence.Unproven
                !result.executeEntered()
                data.peer.bytesSeen.get() == 0
            }
        } else {
            boolean exactAuthorization = data.peer.requests.first().values('Authorization') == [PREFIX + material]
            verifyAll {
                result instanceof TransportExchange.Received
                result.executeEntered()
                data.peer.requests.size() == 1
                exactAuthorization
            }
        }
        verifyAll {
            data.borrowCount.get() == 1
            cleared
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        profile                | scenario
        HeaderBound.DEFAULT    | LoanScenario.ONE_BYTE_OVER
        HeaderBound.CONFIGURED | LoanScenario.ONE_BYTE_OVER
        HeaderBound.CONFIGURED | LoanScenario.NON_VISIBLE_MATERIAL
    }

    def "a source refusal before synchronous consumption writes nothing and clears the source buffer"() {
        given:
        char[] loan = 'local-source-disagreement'.toCharArray()
        def data = new HttpTransportTestData()
        def credentials = data.publication(loan) { CredentialUseResult.UNAVAILABLE }
        def sender = data.open(registration: data.registration(credentials: true), credentials: credentials)
        def original = data.original()
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        boolean cleared = isCleared(loan)
        verifyAll {
            result.reason() == HandoffStopReason.CREDENTIALS
            !result.executeEntered()
            data.peer.bytesSeen.get() == 0
            data.borrowCount.get() == 1
            cleared
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    def "unavailable credentials stop the exchange without delivery or execution"() {
        given:
        def data = new HttpTransportTestData()
        def deliveries = new AtomicInteger()
        CredentialSource unavailable = { request, consumer -> CredentialUseResult.UNAVAILABLE }
        CredentialSource credentials = { request, consumer ->
            unavailable.useOnce(request, { char[] material ->
                deliveries.incrementAndGet()
                consumer.use(material)
            })
        }
        def sender = data.open(registration: data.registration(credentials: true), credentials: credentials)
        def original = data.original()
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result.reason() == HandoffStopReason.CREDENTIALS
            !result.executeEntered()
            data.peer.bytesSeen.get() == 0
            deliveries.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }

    private static boolean isCleared(char[] loan) {
        Arrays.equals(loan, new char[loan.length])
    }
}
