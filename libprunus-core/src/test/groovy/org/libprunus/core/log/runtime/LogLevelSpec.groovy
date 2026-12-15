package org.libprunus.core.log.runtime

import org.libprunus.core.log.annotation.MethodLoggingProfile
import org.slf4j.Logger
import spock.lang.Specification

class LogLevelSpec extends Specification {

    def "values returns all six levels in strict declaration order"() {
        expect:
        LogLevel.values() == [LogLevel.TRACE, LogLevel.DEBUG, LogLevel.INFO, LogLevel.WARN, LogLevel.ERROR, LogLevel.OFF] as LogLevel[]
    }

    def "the annotation entry and exit members are log levels that default to info"() {
        given:
        def entry = MethodLoggingProfile.getDeclaredMethod('entryLevel')
        def exit = MethodLoggingProfile.getDeclaredMethod('exitLevel')

        expect:
        entry.returnType == LogLevel
        exit.returnType == LogLevel
        entry.defaultValue == LogLevel.INFO
        exit.defaultValue == LogLevel.INFO
    }

    def "isEnabled delegates to the matching SLF4J predicate per level and returns its result"() {
        given:
        def logger = Mock(Logger)

        when:
        def result = level.isEnabled(logger)

        then:
        result == probeResult
        1 * logger."$predicate"() >> probeResult
        0 * logger._

        where:
        level          | predicate        | probeResult
        LogLevel.TRACE | 'isTraceEnabled' | true
        LogLevel.TRACE | 'isTraceEnabled' | false
        LogLevel.DEBUG | 'isDebugEnabled' | true
        LogLevel.DEBUG | 'isDebugEnabled' | false
        LogLevel.INFO  | 'isInfoEnabled'  | true
        LogLevel.INFO  | 'isInfoEnabled'  | false
        LogLevel.WARN  | 'isWarnEnabled'  | true
        LogLevel.WARN  | 'isWarnEnabled'  | false
        LogLevel.ERROR | 'isErrorEnabled' | true
        LogLevel.ERROR | 'isErrorEnabled' | false
    }

    def "OFF isEnabled returns false without ever touching the logger argument across mock-and-null logger inputs"() {
        given:
        def mockLogger = Mock(Logger)

        when:
        def mockResult = LogLevel.OFF.isEnabled(mockLogger)
        def nullResult = LogLevel.OFF.isEnabled(null)

        then:
        !mockResult
        !nullResult
        noExceptionThrown()
        0 * mockLogger._
    }

}
