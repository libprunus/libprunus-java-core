package org.libprunus.ai.client

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.request.CallRequest
import org.slf4j.LoggerFactory
import spock.lang.AutoCleanup
import spock.lang.Specification

class ModelClientObservationPerformanceSpec extends Specification {
    private static final int WARMUP_OPERATIONS = 20_000
    private static final int OPERATIONS_PER_SAMPLE = 20_000
    private static final int SAMPLES = 5
    private static final long MINIMUM_EVENT_BYTES = 48

    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def 'a refused preparation allocates less on the warmed default-off path than the enabled control doing identical work'() {
        given:
        def client = host.client()
        def request = host.request(delivery: Delivery.STREAM)
        def logger = (Logger) LoggerFactory.getLogger(RuleRefusal)
        def previousLevel = logger.level
        def discarding = new AppenderBase<ILoggingEvent>() {
            @Override
            protected void append(ILoggingEvent event) {}
        }
        discarding.start()
        logger.addAppender(discarding)
        logger.level = Level.INFO
        run(client, request, WARMUP_OPERATIONS)
        logger.level = Level.DEBUG
        run(client, request, WARMUP_OPERATIONS)

        when:
        def off = []
        def enabled = []
        SAMPLES.times {
            logger.level = Level.INFO
            off << measure(client, request)
            logger.level = Level.DEBUG
            enabled << measure(client, request)
        }
        println("Refused preparation allocation minima (bytes per operation): default-off ${off.min()}, enabled ${enabled.min()}")

        then:
        verifyAll {
            off.size() == SAMPLES
            enabled.size() == SAMPLES
            enabled.min() - off.min() >= MINIMUM_EVENT_BYTES
        }

        cleanup:
        logger?.detachAppender(discarding)
        discarding?.stop()
        logger?.level = previousLevel
    }

    private static long measure(ModelClient client, CallRequest request) {
        def threads = ManagementFactory.threadMXBean as ThreadMXBean
        long before = threads.currentThreadAllocatedBytes
        run(client, request, OPERATIONS_PER_SAMPLE)
        (threads.currentThreadAllocatedBytes - before).intdiv(OPERATIONS_PER_SAMPLE)
    }

    private static void run(ModelClient client, CallRequest request, int operations) {
        for (int index = 0; index < operations; index++) {
            if (!(client.prepare(request) instanceof Preparation.Refused)) {
                throw new AssertionError('The unregistered route must be refused')
            }
        }
    }
}
