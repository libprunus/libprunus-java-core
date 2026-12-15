package org.libprunus.ai.logging.fixture

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory

class RefusalLogCapture implements AutoCloseable {

    static final String PROBE = 'fixture-probe-quartz'
    static final int PROBE_NUMBER = 7_319_026

    private static final InheritableThreadLocal<Object> CASE_PROBE = new InheritableThreadLocal<>()

    private final Logger logger
    private final ListAppender<ILoggingEvent> appender
    private final Object previousProbe
    private final boolean includeWorkers
    private final Level previousLevel
    private final boolean restoreLevel

    RefusalLogCapture() {
        this('org.libprunus.ai')
    }

    RefusalLogCapture(Class<?> owner) {
        this(owner.name)
    }

    RefusalLogCapture(String loggerName) {
        this(loggerName, false, null)
    }

    RefusalLogCapture(String loggerName, Level level) {
        this(loggerName, false, level)
    }

    static RefusalLogCapture includingCaseWorkers(Class<?> owner) {
        new RefusalLogCapture(owner.name, true, null)
    }

    private RefusalLogCapture(String loggerName, boolean includeWorkers, Level level) {
        this.includeWorkers = includeWorkers
        previousProbe = CASE_PROBE.get()
        def probe = includeWorkers ? new Object() : null
        if (includeWorkers) {
            CASE_PROBE.set(probe)
        }
        appender = new CaseAppender(probe)
        logger = (Logger) LoggerFactory.getLogger(loggerName)
        appender.start()
        logger.addAppender(appender)
        previousLevel = logger.level
        restoreLevel = level != null
        if (restoreLevel) {
            logger.level = level
        }
    }

    List<ILoggingEvent> getEvents() {
        appender.list
    }

    void assertRefusal(String rule, String subject) {
        assertRefusals([[rule, subject]])
    }

    void assertRefusal(String rule, String subject, String... probes) {
        assert probes != null && probes.length > 0
        assertEvents([[rule, subject]])
        probes.each { probe -> assertProbeAbsent(probe) }
    }

    void assertRefusals(List<List<String>> expected, String probe = PROBE) {
        assertEvents(expected)
        assertProbeAbsent(probe)
    }

    void assertEvents(List<List<String>> expected) {
        assert !expected.isEmpty()
        assert events.size() == expected.size()
        events.eachWithIndex { event, index ->
            boolean debug = event.level == Level.DEBUG
            boolean templateMatches = event.message == 'Refused by {} ({})'
            boolean argumentsMatch = event.argumentArray.toList() == expected[index]
            boolean throwableAbsent = event.throwableProxy == null
            assert debug
            assert templateMatches
            assert argumentsMatch
            assert throwableAbsent
        }
    }

    void assertProbeAbsent(String probe) {
        assert probe != null && !probe.isEmpty()
        assert !events.isEmpty()
        events.each { event ->
            boolean markerAbsent = !event.message.contains(probe) && !event.formattedMessage.contains(probe) &&
                    !event.argumentArray.any { String.valueOf(it).contains(probe) }
            assert markerAbsent
        }
    }

    private static final class CaseAppender extends ListAppender<ILoggingEvent> {
        private final Thread owner = Thread.currentThread()
        private final Object probe

        CaseAppender(Object probe) {
            this.probe = probe
        }

        @Override
        protected void append(ILoggingEvent event) {
            if (Thread.currentThread().is(owner) || (probe != null && probe.is(CASE_PROBE.get()))) {
                super.append(event)
            }
        }
    }

    @Override
    void close() {
        logger.detachAppender(appender)
        appender.stop()
        if (restoreLevel) {
            logger.level = previousLevel
        }
        if (includeWorkers) {
            if (previousProbe == null) {
                CASE_PROBE.remove()
            } else {
                CASE_PROBE.set(previousProbe)
            }
        }
    }
}
