package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response

import org.libprunus.ai.admission.SlotCoordinator
import org.libprunus.ai.admission.SlotHolding
import org.libprunus.ai.admission.SlotReading
import org.libprunus.ai.admission.SlotReservation
import org.libprunus.ai.http.fixture.ExclusiveSlots
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.protocol.TransportExchange
import spock.lang.Specification

class ExchangeSenderSlotAliasIntegrationSpec extends Specification {

    def "two endpoints registered with one physical slot share its authority so a hold by one fences the other"() {
        given:
        def data = new HttpTransportTestData()
        def alias = new DestinationBinding(new EndpointId('slot-alias'), data.destination.receiver(), data.destination.account())
        def candidate = ExclusiveSlots.candidate()
        def slots = ExclusiveSlots.of(candidate)
        def sender = data.open(
            endpoints: [
                data.endpoint(slotRegistration: slots.registration),
                data.endpoint(registration: data.registration(destination: alias), slotRegistration: slots.registration)
            ],
            slotCoordinator: SlotCoordinator.create(slots.authority))
        def deadline = data.time.instant().plusSeconds(5)
        def primary = data.original(notAfter: deadline)
        def aliased = data.original(destination: alias, notAfter: deadline)
        def primaryRequest = slots.request(candidate, primary.destination(), primary.exchange(), deadline)
        def aliasedRequest = slots.request(candidate, alias, aliased.exchange(), deadline)
        def held = slots.authority.hold(primaryRequest).reservation()
        data.peer.reply(response(200))

        when:
        def fenced = slots.authority.hold(aliasedRequest)
        def primaryResult = data.send(sender, primary, slot: held)
        def aliasedResult = data.send(sender, aliased, slot: new SlotReservation(held.id(), aliasedRequest))
        def reading = slots.authority.held(candidate.physical())
        data.closeAndDrain(sender)

        then:
        verifyAll {
            fenced instanceof SlotHolding.Busy
            primaryResult instanceof TransportExchange.Received
            aliasedResult instanceof TransportExchange.StoppedBeforeHandoff
            aliasedResult.reason() == HandoffStopReason.ADMISSION
            !aliasedResult.executeEntered()
            reading == new SlotReading.Held(held)
            data.peer.requests*.start() == ["GET ${primary.request().path()} HTTP/1.1".toString()]
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()
    }
}
