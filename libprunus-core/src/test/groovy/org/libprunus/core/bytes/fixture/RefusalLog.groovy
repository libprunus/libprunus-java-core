package org.libprunus.core.bytes.fixture

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory

final class RefusalLog implements AutoCloseable {

    private final Logger logger = (Logger) LoggerFactory.getLogger('org.libprunus.core.bytes')
    private final Level previousLevel = logger.level
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>()

    RefusalLog() {
        appender.context = logger.loggerContext
        appender.start()
        logger.level = Level.DEBUG
        logger.addAppender(appender)
    }

    boolean isEmpty() {
        appender.list.isEmpty()
    }

    boolean recordedOnly(String message) {
        assert appender.list*.level == [Level.DEBUG]
        assert appender.list*.formattedMessage == [message]
        assert appender.list[0].throwableProxy == null
        true
    }

    @Override
    void close() {
        logger.detachAppender(appender)
        logger.level = previousLevel
        appender.stop()
    }
}
