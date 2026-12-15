package org.libprunus.document.archive.fixture

import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import org.libprunus.crypto.zip.EncryptedZipWriter

final class ZipWriterRefusalLog extends Handler {
    private final Logger logger = Logger.getLogger(EncryptedZipWriter.packageName)
    private final Level previousLevel = logger.level
    private final long ownerThread = Thread.currentThread().threadId()
    private final List<LogRecord> records = []

    ZipWriterRefusalLog() {
        logger.addHandler(this)
        logger.level = Level.ALL
    }

    List<List<?>> events() {
        records.collect { [it.level, it.message, it.thrown] }
    }

    @Override
    void publish(LogRecord record) {
        if (record.longThreadID == ownerThread) {
            records.add(record)
        }
    }

    @Override
    void flush() {}

    @Override
    void close() {
        logger.removeHandler(this)
        logger.level = previousLevel
    }
}
