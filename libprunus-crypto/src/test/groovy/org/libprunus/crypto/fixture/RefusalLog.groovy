package org.libprunus.crypto.fixture

import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import java.util.logging.SimpleFormatter
import org.libprunus.crypto.PasswordGenerator

final class RefusalLog extends Handler {
    static final String RESOURCE = 'org.libprunus.crypto.PasswordGenerator'

    private static final String TEMPLATE = 'password generator refused: rule={0} operation={1}'

    private final Logger logger = Logger.getLogger(PasswordGenerator.name)
    private final Level previousLevel = logger.level
    private final boolean previousUseParentHandlers = logger.useParentHandlers
    private final long ownerThread = Thread.currentThread().threadId()
    private final List<LogRecord> records = []

    RefusalLog() {
        formatter = new SimpleFormatter()
        logger.addHandler(this)
        logger.useParentHandlers = false
        logger.level = Level.FINE
    }

    boolean isEmpty() {
        records.isEmpty()
    }

    boolean matches(String rule, String operation) {
        assert records.size() == 1
        def record = records.first()
        assert record.level == Level.FINE
        assert record.loggerName == PasswordGenerator.name
        assert record.message == TEMPLATE
        assert record.parameters?.toList() == [rule, operation]
        assert formatter.formatMessage(record) == "password generator refused: rule=$rule operation=$operation"
        assert record.thrown == null
        true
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
        logger.useParentHandlers = previousUseParentHandlers
        logger.level = previousLevel
    }
}
