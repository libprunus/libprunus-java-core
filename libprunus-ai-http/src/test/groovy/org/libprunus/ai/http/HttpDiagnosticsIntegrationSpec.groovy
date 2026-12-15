package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.AppenderBase
import java.util.concurrent.ConcurrentLinkedQueue
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.protocol.TransportExchange
import org.slf4j.LoggerFactory
import spock.lang.Specification

class HttpDiagnosticsIntegrationSpec extends Specification {

    def "a real Bearer request emits permitted Apache diagnostics without exposing the loan"() {
        given:
        def auth = 'local-auth-canary'
        def body = 'local-body-canary'
        def data = new HttpTransportTestData()
        def credentials = data.publication(auth.toCharArray())
        Logger apache = (Logger) LoggerFactory.getLogger('org.apache.hc.client5.http')
        def capture = new CapturedEvents()
        capture.context = apache.loggerContext
        capture.start()
        apache.addAppender(capture)
        def sender = data.open(registration: data.registration(credentials: true), credentials: credentials)
        def original = data.original()
        data.peer.reply(response(200, '', '"' + body + '"'))

        when:
        def result = data.send(sender, original)
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        boolean authOnWire = data.peer.requests.first().values('Authorization') == ['Bearer ' + auth]
        boolean markersAbsent = capture.events.every { event ->
            [auth, body, 'local-proof'].every { marker -> !capture.render(event).contains(marker) }
        }
        verifyAll {
            result instanceof TransportExchange.Received
            authOnWire
            capture.events.any { it.loggerName.startsWith('org.apache.hc.client5.http.') }
            markersAbsent
        }

        cleanup:
        try {
            data?.close()
        } finally {
            apache?.detachAppender(capture)
            capture?.stop()
        }
    }

    private static final class CapturedEvents extends AppenderBase<ILoggingEvent> {
        final Queue<ILoggingEvent> events = new ConcurrentLinkedQueue<>()

        @Override
        protected void append(ILoggingEvent event) {
            event.prepareForDeferredProcessing()
            events.add(event)
        }

        static String render(ILoggingEvent event) {
            [event.formattedMessage, event.argumentArray?.toList(), event.keyValuePairs, event.mdcPropertyMap,
             event.throwableProxy == null ? '' : ThrowableProxyUtil.asString(event.throwableProxy)].toString()
        }
    }
}
