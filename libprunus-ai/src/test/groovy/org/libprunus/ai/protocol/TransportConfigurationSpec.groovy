package org.libprunus.ai.protocol

import static org.libprunus.ai.routing.fixture.RoutingTestData.endpoint

import java.time.Instant
import java.time.InstantSource
import java.util.concurrent.Executors
import java.util.function.LongSupplier
import org.libprunus.ai.admission.LargeResponsePermits
import org.libprunus.ai.admission.SendCapacityPool
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.construction.ConstructionBounds
import spock.lang.Specification

class TransportConfigurationSpec extends Specification {

    def "a configuration owns its bounded endpoint list and retains the original assembly dependencies"() {
        given:
        def bounds = ConstructionBounds.builder().items(1).build()
        def scheduler = Executors.newSingleThreadScheduledExecutor()
        def capacity = SendCapacityPool.create(1)
        def permits = Stub(LargeResponsePermits)
        def registration = endpoint()
        def profile = ReceptionLimits.builder().build()
        def profileSource = [profile]
        def entry = TransportConfiguration.Endpoint.builder(bounds).registration(registration)
            .receptionProfiles(profileSource).build()
        def supplied = [entry]

        when:
        def configured = TransportConfiguration.builder(bounds).endpoints(supplied).capacity(capacity)
            .largeResponsePermits(permits)
            .utc(InstantSource.fixed(Instant.EPOCH)).monotonicTime({ 2L } as LongSupplier).scheduler(scheduler).build()
        supplied.clear()
        profileSource.clear()

        then:
        verifyAll {
            configured.bounds().is(bounds)
            configured.capacity().is(capacity)
            configured.largeResponsePermits().is(permits)
            configured.scheduler().is(scheduler)
            configured.endpoints() == [entry]
            entry.registration().is(registration)
            entry.receptionProfiles() == [profile]
            entry.maximumHeaderCount() == profile.headerCount()
            entry.maximumHeaderBytes() == profile.headerBytes()
            entry.credentials().isEmpty()
            configured.traceContextSource().isEmpty()
        }

        cleanup:
        scheduler?.shutdownNow()
    }

    def "configuration refuses an endpoint list above the effective item bound"() {
        given:
        def bounds = ConstructionBounds.builder().items(1).build()
        def scheduler = Executors.newSingleThreadScheduledExecutor()
        def capacity = SendCapacityPool.create(1)
        def first = TransportConfiguration.Endpoint.builder(bounds).registration(endpoint())
            .receptionProfiles([ReceptionLimits.builder().build()]).build()
        def second = TransportConfiguration.Endpoint.builder(bounds)
            .registration(endpoint(origin: URI.create('https://different.invalid')))
            .receptionProfiles([ReceptionLimits.builder().build()]).build()

        when:
        TransportConfiguration.builder(bounds).endpoints([first, second]).capacity(capacity)
            .largeResponsePermits(Stub(LargeResponsePermits))
            .utc(InstantSource.fixed(Instant.EPOCH)).monotonicTime({ 2L } as LongSupplier).scheduler(scheduler).build()

        then:
        thrown(IllegalArgumentException)
        !scheduler.isShutdown()

        cleanup:
        scheduler?.shutdownNow()
    }

    def "configuration requires a large response permit port"() {
        given:
        def bounds = ConstructionBounds.builder().build()
        def scheduler = Executors.newSingleThreadScheduledExecutor()
        def entry = TransportConfiguration.Endpoint.builder(bounds).registration(endpoint())
            .receptionProfiles([ReceptionLimits.builder().build()]).build()

        when:
        TransportConfiguration.builder(bounds).endpoints([entry]).capacity(SendCapacityPool.create(1))
            .utc(InstantSource.fixed(Instant.EPOCH)).monotonicTime({ 2L } as LongSupplier).scheduler(scheduler).build()

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Large response permits is required'
            !scheduler.isShutdown()
        }

        cleanup:
        scheduler?.shutdownNow()
    }
}
