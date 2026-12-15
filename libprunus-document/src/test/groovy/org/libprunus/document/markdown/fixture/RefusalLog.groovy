package org.libprunus.document.markdown.fixture

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.libprunus.document.DocumentRefusal
import org.libprunus.document.rendering.MarkdownRefusal
import org.slf4j.LoggerFactory

final class RefusalLog implements AutoCloseable {
    private final Map<Logger, Level> previousLevels
    private final long threadId = Thread.currentThread().threadId()
    private final ListAppender<ILoggingEvent> appender = new ListAppender<ILoggingEvent>() {
        @Override
        protected void append(ILoggingEvent event) {
            if (Thread.currentThread().threadId() == threadId) {
                super.append(event)
            }
        }
    }

    RefusalLog(String... additionalLoggerNames) {
        previousLevels = ([DocumentRefusal.name, MarkdownRefusal.name] + additionalLoggerNames.toList()).collectEntries {
            Logger logger = (Logger) LoggerFactory.getLogger(it)
            [(logger): logger.level]
        }
        appender.context = previousLevels.keySet().first().loggerContext
        appender.start()
        previousLevels.keySet().each { logger ->
            logger.level = Level.DEBUG
            logger.addAppender(appender)
        }
    }

    List<List<Object>> events() {
        appender.list.collect { [it.loggerName, it.level, it.formattedMessage, it.throwableProxy] }
    }

    void clear() {
        appender.list.clear()
    }

    @Override
    void close() {
        previousLevels.each { logger, level ->
            logger.detachAppender(appender)
            logger.level = level
        }
        appender.stop()
    }
}
