package org.libprunus.ai.protocol

import static org.libprunus.ai.client.fixture.ClientWindow.WAIT
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.routing.fixture.RoutingTestData.endpoint
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotRegistration

import java.time.Instant
import java.time.InstantSource
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.libprunus.ai.admission.LargeResponsePermits
import org.libprunus.ai.admission.LocalSlotAuthority
import org.libprunus.ai.admission.SendCapacityPool
import org.libprunus.ai.admission.SlotCoordinator
import org.libprunus.ai.admission.SlotReading
import org.libprunus.ai.catalog.ReceptionLimits
import spock.lang.Specification

class TransportAssemblySpec extends Specification {
    private static final long POSITIVE_THRESHOLD = 1024
    private enum Setup { VERIFIED_SLOT, DUPLICATE_ENDPOINT, NO_LIMIT, NO_COORDINATOR, UNKNOWN_SLOT, INVALID_THRESHOLD }

    def 'transport assembly validates the installed endpoints and slot proofs before making a threshold available'() {
        given:
        def scheduler = Executors.newSingleThreadScheduledExecutor()
        def registration = slotRegistration()
        def slots = setup == Setup.UNKNOWN_SLOT ? Set.of() : registration.exclusiveLimits().keySet()
        def coordinator = SlotCoordinator.create(LocalSlotAuthority.create(registration, slots))
        def entry = TransportConfiguration.Endpoint.builder(PROFILE).registration(endpoint())
            .receptionProfiles([ReceptionLimits.builder().build()])
        switch (setup) {
            case Setup.NO_LIMIT -> entry.slotRegistration(slotRegistration(exclusiveLimits: [:]))
            case Setup.VERIFIED_SLOT, Setup.NO_COORDINATOR, Setup.UNKNOWN_SLOT -> entry.slotRegistration(registration)
            case Setup.DUPLICATE_ENDPOINT, Setup.INVALID_THRESHOLD -> { }
        }
        def installed = entry.build()
        def permits = Mock(LargeResponsePermits)
        def builder = TransportConfiguration.builder(PROFILE).endpoints(setup == Setup.DUPLICATE_ENDPOINT ? [installed, installed] : [installed])
            .capacity(SendCapacityPool.create(1)).largeResponsePermits(permits).utc(InstantSource.fixed(Instant.EPOCH))
            .monotonicTime({ 0L }).scheduler(scheduler)
        if (setup != Setup.NO_COORDINATOR) builder.slotCoordinator(coordinator)
        def configuration = builder.build()
        Long threshold = null
        IllegalArgumentException refusal = null

        when:
        try {
            threshold = TransportAssembly.validate(configuration)
        } catch (IllegalArgumentException failure) {
            refusal = failure
        }

        then:
        thresholdReads * permits.thresholdBytes() >> permitsThreshold
        0 * permits._
        verifyAll {
            threshold == acceptedThreshold
            refusal?.message == diagnostic
            !scheduler.isShutdown()
            if (setup == Setup.VERIFIED_SLOT) {
                assert registration.exclusiveLimits().keySet().every { coordinator.held(it) instanceof SlotReading.Empty }
            }
        }

        cleanup:
        if (scheduler != null) {
            scheduler.shutdownNow()
            assert scheduler.awaitTermination(WAIT.toNanos(), TimeUnit.NANOSECONDS): 'Stopping transport scheduler'
        }

        where:
        setup                       | permitsThreshold  || thresholdReads | acceptedThreshold  | diagnostic
        Setup.VERIFIED_SLOT         | POSITIVE_THRESHOLD || 1              | POSITIVE_THRESHOLD | null
        Setup.DUPLICATE_ENDPOINT    | POSITIVE_THRESHOLD || 0              | null               | 'Duplicate transport endpoint'
        Setup.NO_LIMIT              | POSITIVE_THRESHOLD || 0              | null               | 'Exclusive endpoint requires verified registration'
        Setup.NO_COORDINATOR        | POSITIVE_THRESHOLD || 0              | null               | 'Exclusive endpoint requires verified registration'
        Setup.UNKNOWN_SLOT          | POSITIVE_THRESHOLD || 0              | null               | 'Exclusive endpoint requires verified registration'
        Setup.INVALID_THRESHOLD    | 0L                 || 1              | null               | 'Large response threshold must be positive'
    }

    def 'an unclassified implementation assembly error cannot escape as a caller diagnostic'() {
        given:
        def original = new IllegalArgumentException('Unexpected assembly detail')

        when:
        def problem = TransportAssembly.failure(original)

        then:
        verifyAll {
            problem.message == 'HTTP transport assembly failed'
            problem.cause == null
        }
    }
}
