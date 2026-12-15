package org.libprunus.ai.protocol

import java.lang.classfile.ClassFile
import java.net.InetSocketAddress
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.routing.FirstWriteFact
import org.libprunus.ai.routing.FirstWriteObservation
import org.libprunus.ai.routing.FirstWriteObserver
import spock.lang.Specification

class ConnectionAuthorizationSpec extends Specification {

    def "authorization has distinct affirmative denied and unavailable decisions"() {
        when:
        def decisions = ConnectionAuthorization.Decision.values().toList().toSet()

        then:
        decisions == Set.of(ConnectionAuthorization.Decision.ALLOW,
            ConnectionAuthorization.Decision.DENY, ConnectionAuthorization.Decision.UNAVAILABLE)
    }

    def "authorization sees selected connection facts and returns only a decision"() {
        when:
        def authorization = methods(ConnectionAuthorization)
        def observation = methods(ConnectionObservation)
        def connection = methods(ConnectionObservation.ConnectionIdentity)
        def resolution = methods(ConnectionObservation.ResolutionObservation)

        then:
        verifyAll {
            authorization == Set.of(signature('decide', ConnectionAuthorization.Decision, ConnectionObservation))
            observation == Set.of(
                signature('exchange', ExchangeId),
                signature('destination', DestinationBinding),
                signature('connection', ConnectionObservation.ConnectionIdentity),
                signature('resolution', ConnectionObservation.ResolutionObservation)
            )
            connection.isEmpty()
            resolution == Set.of(
                signature('peer', InetSocketAddress),
                signature('resolvedAddress', Optional),
                signature('proxyTarget', Optional)
            )
        }
    }

    def "first-write observation has its own exchange-scoped watch and fact callback"() {
        when:
        def observation = methods(FirstWriteObservation)
        def observer = methods(FirstWriteObserver)

        then:
        observation == Set.of(signature('watchFirstWrite', Optional, ExchangeId, FirstWriteObserver))
        observer == Set.of(signature('written', Void.TYPE, FirstWriteFact))
    }

    private static String signature(String name, Class<?> result, Class<?>... parameters) {
        name + '(' + parameters.collect { it.descriptorString() }.join() + ')' + result.descriptorString()
    }

    private static Set<String> methods(Class<?> type) {
        def resource = '/' + type.name.replace('.', '/') + '.class'
        type.getResourceAsStream(resource).withCloseable { stream ->
            ClassFile.of().parse(stream.readAllBytes()).methods().collect { method ->
                method.methodName().stringValue() + method.methodType().stringValue()
            }.toSet()
        }
    }
}
