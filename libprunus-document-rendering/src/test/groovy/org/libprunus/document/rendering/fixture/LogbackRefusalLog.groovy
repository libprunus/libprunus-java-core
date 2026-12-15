package org.libprunus.document.rendering.fixture

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory

final class LogbackRefusalLog implements AutoCloseable {

    private final Logger logger
    private final Level previousLevel
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>()

    LogbackRefusalLog(Class<?> loggerOwner) {
        logger = (Logger) LoggerFactory.getLogger(loggerOwner)
        previousLevel = logger.level
        appender.context = logger.loggerContext
        appender.start()
        logger.level = Level.ALL
        logger.addAppender(appender)
    }

    List<List<Object>> events() {
        appender.list.collect { [it.level, it.formattedMessage, it.throwableProxy] }
    }

    @Override
    void close() {
        logger.detachAppender(appender)
        logger.level = previousLevel
        appender.stop()
    }
}
