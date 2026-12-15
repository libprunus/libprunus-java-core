package org.libprunus.ai.client

import static java.util.concurrent.TimeUnit.NANOSECONDS
import static org.libprunus.ai.client.fixture.ClientWindow.WAIT
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.outcome.*
import org.libprunus.ai.wire.Header
import org.libprunus.ai.wire.ReceiveBoundary
import org.libprunus.core.bytes.Bytes
import spock.lang.AutoCleanup
import spock.lang.Specification

class RequestHandoffIntegrationSpec extends Specification {
    private static final long CAPACITY_WAIT_NANOS = WAIT.dividedBy(4).toNanos()

    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def 'one submission delivers the approved body and returns the original exchange proof separately from the answer'() {
        given:
        def client = host.client()
        def frozen = client.prepare(host.request()).call()
        def exchange = new ExchangeId('first-exchange')
        def starts = new AtomicInteger()
        def attempt = [exchange: { exchange }, consume: { starts.incrementAndGet(); SendOptions.Start.ALLOW }] as SendOptions.Attempt
        def options = SendOptions.builder().window(host.time.original()).attempt(attempt).capacity(policy).build()

        when:
        def result = client.send(frozen, options)

        then:
        verifyAll {
            host.peer.requests()*.method() == ['POST']
            host.peer.requests()*.target() == ['/generate']
            host.peer.requests()*.body() == [utf8('{"prompt":"Écrire «a»."}')]
            frozen.request().body() == host.peer.requests().first().body()
            starts.get() == 1
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().answer().value() == new Answer.Text('kite')
            result.handoff() instanceof HandoffEvidence.Proven
            result.handoff().exchange() == exchange
        }

        where:
        policy << SendOptions.Capacity.values()
    }

    def 'a blocked sender claims released physical capacity within its original budget'() {
        given:
        def pool = org.libprunus.ai.admission.SendCapacityPool.create(1)
        def ticket = pool.tryReserve().orElseThrow()
        def waiting = new java.util.concurrent.CountDownLatch(1)
        def next = java.util.concurrent.CompletableFuture.supplyAsync {
            pool.awaitReservation({
                waiting.countDown()
                CAPACITY_WAIT_NANOS
            } as java.util.function.LongSupplier)
        }

        when:
        assert waiting.await(CAPACITY_WAIT_NANOS, NANOSECONDS): 'Waiting for the capacity request'
        ticket.close()
        def reserved = next.get(CAPACITY_WAIT_NANOS, NANOSECONDS).orElseThrow()

        then:
        pool.tryReserve().empty

        cleanup:
        reserved?.close()
        ticket?.close()
    }

    def 'an expired original window returns not started without consuming the attempt or sending a body'() {
        given:
        def client = host.client()
        def frozen = client.prepare(host.request()).call()
        def starts = new AtomicInteger()
        def attempt = [exchange: { new ExchangeId('expired') }, consume: { starts.incrementAndGet(); SendOptions.Start.ALLOW }] as SendOptions.Attempt
        def options = SendOptions.builder().window(host.time.original()).attempt(attempt).build()
        host.time.expire()

        when:
        def result = client.send(frozen, options)

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.NotStarted
            result.handoff() instanceof HandoffEvidence.Unproven
            starts.get() == 0
            host.peer.requests().empty
        }
    }

    def 'a pre-execute authority stop keeps the original exchange unproven and sends no body'() {
        given:
        def client = host.client()
        def frozen = client.prepare(host.request()).call()
        def exchange = new ExchangeId('authority-stop')
        def attempt = [exchange: { exchange }, consume: { decision }] as SendOptions.Attempt
        def options = SendOptions.builder().window(host.time.original()).attempt(attempt).build()

        when:
        def result = client.send(frozen, options)

        then:
        result.exchange() == exchange
        result.outcome() == new CallOutcome.StoppedBeforeHandoff(HandoffStopReason.AUTHORITY)
        result.handoff() instanceof HandoffEvidence.Unproven
        host.peer.requests().empty

        where:
        decision << [SendOptions.Start.CLOSED, SendOptions.Start.UNAVAILABLE]
    }

    def 'a consumed frozen call cannot submit again'() {
        given:
        def client = host.client()
        def frozen = client.prepare(host.request()).call()
        def options = SendOptions.builder().window(host.time.original()).build()
        assert client.send(frozen, options).outcome() instanceof CallOutcome.Answered

        when:
        def duplicate = client.send(frozen, options)

        then:
        verifyAll {
            duplicate.outcome() == new CallOutcome.StoppedBeforeHandoff(HandoffStopReason.ADMISSION)
            duplicate.handoff() instanceof HandoffEvidence.Unproven
            host.peer.requests()*.body() == [frozen.request().body()]
        }
    }

    def 'a different client refuses the original frozen position before submission'() {
        given:
        def frozen = host.client().prepare(host.request()).call()
        def other = host.client()

        when:
        other.send(frozen, SendOptions.builder().window(host.time.original()).build())

        then:
        thrown(IllegalArgumentException)
        host.peer.requests().empty
    }

    def 'the receive ledger retains a complete record above the default allocation ceiling'() {
        given:
        int chunkBytes = 8192
        int recordBytes = Bytes.MAXIMUM_SIZE + 1
        def limits = ReceptionLimits.builder(recordBytes).recordBytes(recordBytes).build()
        def records = []
        def receive = ReceiveBoundary.open(ReceiveBoundary.Format.JSON, limits, {
            records.add(it.data().size())
            ReceiveBoundary.RecordDisposition.ACCEPT
        })
        def chunk = ByteBuffer.allocate(chunkBytes)

        when:
        for (int count = 0; count < recordBytes; count += chunkBytes) {
            chunk.clear().limit(Math.min(chunkBytes, recordBytes - count))
            receive.acceptIdentity(chunk, Long.MAX_VALUE)
        }
        receive.finish()

        then:
        records == [recordBytes]
        receive.state() == ReceiveBoundary.State.ENDED
        receive.retainedDecodedBytes() == 0L
    }

    def 'a header beyond the encoded byte limit is refused before request handoff'() {
        given:
        def bounds = ConstructionBounds.builder().headerFieldBytes(1).build()

        when:
        Header.builder(bounds).name('x').value('é')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Header value exceeds the byte limit'
        host.peer.requests().empty
    }
}
