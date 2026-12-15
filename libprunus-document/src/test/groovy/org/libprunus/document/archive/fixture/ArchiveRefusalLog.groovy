package org.libprunus.document.archive.fixture

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.libprunus.document.DocumentRefusal
import org.slf4j.LoggerFactory

final class ArchiveRefusalLog implements AutoCloseable {
    private final Logger logger = (Logger) LoggerFactory.getLogger(DocumentRefusal.packageName)
    private final Level previousLevel = logger.level
    private final Thread ownerThread = Thread.currentThread()
    private final ListAppender<ILoggingEvent> appender = new ListAppender<ILoggingEvent>() {
        @Override
        protected void append(ILoggingEvent event) {
            if (Thread.currentThread() == ownerThread) {
                super.append(event)
            }
        }
    }

    ArchiveRefusalLog() {
        appender.context = logger.loggerContext
        appender.start()
        logger.level = Level.DEBUG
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
