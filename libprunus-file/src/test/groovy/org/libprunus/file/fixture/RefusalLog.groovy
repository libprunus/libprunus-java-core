package org.libprunus.file.fixture

import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import java.util.logging.SimpleFormatter

final class RefusalLog extends Handler implements AutoCloseable {
    private final Logger logger
    private final Level previousLevel
    private final long ownerThread = Thread.currentThread().threadId()
    private final List<LogRecord> records = []

    static RefusalLog capture() {
        new RefusalLog(Logger.getLogger('org.libprunus.file.FileInspectionRefusalLog'))
    }

    private RefusalLog(Logger logger) {
        this.logger = logger
        previousLevel = logger.level
        formatter = new SimpleFormatter()
        logger.addHandler(this)
        logger.level = Level.ALL
    }

    List<String> refusals() {
        records.collect { record -> "${record.level} ${formatter.formatMessage(record)}".toString() }
    }

    boolean omits(String marker) {
        assert !records.isEmpty()
        records.every { record ->
            record.thrown == null && !formatter.formatMessage(record).contains(marker) &&
                    !(record.parameters ?: []).any { String.valueOf(it).contains(marker) }
        }
    }

    @Override
    void publish(LogRecord record) {
        if (record.longThreadID == ownerThread) records.add(record)
    }

    @Override
    void flush() {}

    @Override
    void close() {
        logger.removeHandler(this)
        logger.level = previousLevel
    }
}
