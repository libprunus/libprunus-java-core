package org.libprunus.core.log.runtime

import java.time.LocalDate
import org.libprunus.core.log.annotation.DirectToStringWhitelist
import org.libprunus.core.log.annotation.MaxMessageLength
import spock.lang.Shared
import spock.lang.Specification

class AbstractLogConfigSpec extends Specification {

    @Shared
    AbstractLogConfig config = AbstractLogConfig.DEFAULT

    def "DEFAULT retrieves the default maximum allowed message length constraint"() {
        when:
        def maxLength = config.getMaxMessageLength()

        then:
        maxLength == 512
        maxLength == MaxMessageLength.DEFAULT_VALUE
    }

    def "DEFAULT whitelist agrees with the built-in whitelist for declared types, subtypes and rejected types"() {
        given:
        def builtInTypes = DirectToStringWhitelist.CORE_BUILTIN.toList()
        def candidates = builtInTypes + [String, Integer, Thread.State, LocalDate, Thread, Object, null]

        when:
        def disagreements = candidates.findAll { candidate ->
            boolean expected = candidate != null && builtInTypes.any { it.isAssignableFrom(candidate) }
            config.isWhitelisted(candidate) != expected
        }

        then:
        disagreements.isEmpty()
    }

    def "DEFAULT exposes a stable singleton instance across repeated accesses"() {
        when:
        def a = AbstractLogConfig.DEFAULT
        def b = AbstractLogConfig.DEFAULT

        then:
        a.is(b)
    }

    def "a subclass overriding both abstracts replaces DEFAULT semantics for length and whitelist"() {
        given:
        def custom = new AbstractLogConfig() {
            @Override
            int getMaxMessageLength() { 1 }

            @Override
            boolean isWhitelisted(Class<?> type) { type == Thread }
        }

        expect:
        custom.isWhitelisted(Thread)
        !custom.isWhitelisted(String)
        !custom.isWhitelisted(Integer)
        !custom.isWhitelisted(null)
        custom.getMaxMessageLength() == 1
    }
}
