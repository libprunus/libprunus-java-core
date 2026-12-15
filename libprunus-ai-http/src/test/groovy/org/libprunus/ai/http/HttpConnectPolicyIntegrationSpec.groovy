package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.TransportTestWait.BUDGET

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManager
import org.apache.hc.core5.util.Timeout
import org.libprunus.ai.http.fixture.HttpPeer
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.http.fixture.IdlePoolObserver
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.protocol.TransportExchange
import org.slf4j.LoggerFactory
import spock.lang.Isolated
import spock.lang.Specification

@Isolated
class HttpConnectPolicyIntegrationSpec extends Specification {
    def "same connection policy shares a pool and a distinct policy uses its configured timeout on a new connection"() {
        given:
        def data = new HttpTransportTestData(HttpTransportTestData.transportBounds().build(), HttpPeer.deferredAccept())
        def destinations = [data.destination, alternate(data, 'same-policy'), alternate(data, 'distinct-policy')]
        def sharedTimeout = BUDGET.dividedBy(2)
        def distinctTimeout = BUDGET
        def endpoints = [sharedTimeout, sharedTimeout, distinctTimeout].withIndex().collect { timeout, index ->
            data.endpoint(registration: data.registration(destination: destinations[index], connectTimeout: timeout))
        }
        def sender = data.open(endpoints: endpoints)
        def managerLogger = (Logger) LoggerFactory.getLogger(PoolingAsyncClientConnectionManager)
        def priorLevel = managerLogger.level
        def events = new ListAppender<ILoggingEvent>()
        events.start()
        managerLogger.addAppender(events)
        managerLogger.level = Level.DEBUG
        destinations.each { data.peer.reply(response(200, '', '{}', true)) }
        data.peer.startAccepting()

        when:
        def first = new IdlePoolObserver(data.peer.origin()).withCloseable { pool ->
            def result = data.send(sender, data.original(destination: destinations.first()))
            pool.awaitIdle()
            result
        }
        def results = [first] + destinations.tail().collect { data.send(sender, data.original(destination: it)) }
        data.closeAndDrain(sender)
        def connectAttempts = events.list.findAll { it.message == '{} connecting endpoint to {} ({})' }

        then:
        verifyAll {
            results.size() == destinations.size()
            results.every { it instanceof TransportExchange.Received }
            data.peer.requests.size() == 3
            data.peer.requests*.connectionNumber() == [1, 1, 2]
            connectAttempts.size() == 2
            connectAttempts.collect { it.argumentArray[2] } == [Timeout.of(sharedTimeout), Timeout.of(distinctTimeout)]
            data.capacityReturnedOnce()
        }

        cleanup:
        try {
            data?.close()
        } finally {
            if (events != null) {
                managerLogger.detachAppender(events)
                managerLogger.level = priorLevel
                events.stop()
            }
        }
    }

    private static DestinationBinding alternate(HttpTransportTestData data, String endpoint) {
        new DestinationBinding(new EndpointId(endpoint), data.destination.receiver(), data.destination.account())
    }
}
