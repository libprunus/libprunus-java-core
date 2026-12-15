package org.libprunus.ai.http.fixture

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import java.util.concurrent.ConcurrentLinkedQueue
import org.libprunus.ai.logging.RefusalRule
import org.slf4j.LoggerFactory

final class HttpRefusalEvents extends AppenderBase<ILoggingEvent> implements AutoCloseable {
    private static final InheritableThreadLocal<Object> CASE = new InheritableThreadLocal<>()
    private final Object scope = new Object()
    private final Object previous = CASE.get()
    private final Logger logger = (Logger) LoggerFactory.getLogger('org.libprunus.ai')
    private final Queue<ILoggingEvent> events = new ConcurrentLinkedQueue<>()

    HttpRefusalEvents() {
        CASE.set(scope)
        context = logger.loggerContext
        start()
        logger.addAppender(this)
    }

    @Override
    protected void append(ILoggingEvent event) {
        if (scope.is(CASE.get()) && event.message == 'Refused by {} ({})') {
            events.add(event)
        }
    }

    void assertSingle(RefusalRule rule, String subject) {
        def captured = List.copyOf(events)
        assert captured*.formattedMessage == ["Refused by ${rule.label()} (${subject})".toString()]
        assert captured*.level == [Level.DEBUG]
        assert captured.every { it.throwableProxy == null }
    }

    boolean isEmpty() {
        events.isEmpty()
    }

    @Override
    void close() {
        logger.detachAppender(this)
        stop()
        CASE.set(previous)
    }
}
