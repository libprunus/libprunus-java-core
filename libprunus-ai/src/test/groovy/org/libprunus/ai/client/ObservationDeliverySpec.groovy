package org.libprunus.ai.client

import static org.libprunus.ai.credential.fixture.PublicationTestBarrier.WATCHDOG
import static org.libprunus.ai.outcome.fixture.OutcomeFacts.searchObservation

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.observation.SearchObserver
import spock.lang.Specification

class ObservationDeliverySpec extends Specification {
    private static final int MAXIMUM_BYTES = 8
    private static final int MAXIMUM_RECORDS = 2
    private enum ClosureRule { DRAIN, CLOSE, ZERO_BYTES, EXCESS_BYTES, EXCESS_RECORDS }

    def 'the bounded observer delivers only the successful terminal prefix and refuses overlapping observation'() {
        given:
        def workers = Executors.newSingleThreadExecutor()
        def waiting = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def blocked = workers.submit {
            waiting.countDown()
            assert release.await(WATCHDOG.toNanos(), TimeUnit.NANOSECONDS): 'Waiting for observation submission'
        }
        assert waiting.await(WATCHDOG.toNanos(), TimeUnit.NANOSECONDS): 'Waiting for observation worker'
        def delivery = new ObservationDelivery(workers, 1)
        def limits = ReceptionLimits.builder().observationBytes(MAXIMUM_BYTES).records(MAXIMUM_RECORDS).build()
        def observed = []
        def observer = { fact -> observed.add(fact) } as SearchObserver
        def session = delivery.open(Optional.empty(), Optional.of(observer), limits)
        def competing = delivery.open(Optional.empty(), Optional.of(observer), limits)
        def receive = session.search().orElseThrow()
        def evidence = searchObservation()
        receive.receive(evidence, MAXIMUM_BYTES >> 1)

        when:
        switch (rule) {
            case ClosureRule.DRAIN -> {
                receive.receive(evidence, MAXIMUM_BYTES >> 1)
                session.end()
                receive.receive(evidence, 1)
            }
            case ClosureRule.CLOSE -> session.close()
            case ClosureRule.ZERO_BYTES -> receive.receive(evidence, 0)
            case ClosureRule.EXCESS_BYTES -> receive.receive(evidence, (MAXIMUM_BYTES >> 1) + 1)
            case ClosureRule.EXCESS_RECORDS -> {
                receive.receive(evidence, 1)
                receive.receive(evidence, 1)
            }
        }
        release.countDown()
        blocked.get(WATCHDOG.toNanos(), TimeUnit.NANOSECONDS)
        workers.submit {}.get(WATCHDOG.toNanos(), TimeUnit.NANOSECONDS)

        then:
        verifyAll {
            observed == (rule == ClosureRule.DRAIN ? [evidence, evidence] : [])
            competing.search().isEmpty()
            session.text().isEmpty()
        }

        cleanup:
        release?.countDown()
        session?.close()
        competing?.close()
        if (workers != null) {
            workers.shutdownNow()
            assert workers.awaitTermination(WATCHDOG.toNanos(), TimeUnit.NANOSECONDS): 'Stopping observation worker'
        }

        where:
        rule << ClosureRule.values()
    }
}
