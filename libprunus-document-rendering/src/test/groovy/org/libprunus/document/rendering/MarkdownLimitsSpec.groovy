package org.libprunus.document.rendering

import ch.qos.logback.classic.Level
import org.libprunus.document.rendering.fixture.LogbackRefusalLog
import spock.lang.ResourceLock
import spock.lang.Specification

class MarkdownLimitsSpec extends Specification {

    private static final Map<String, Long> DEFAULTS = [
        maximumSourceCharacters: 65_536L,
        maximumTotalCharacters : 1_048_576L,
        maximumNesting         : 32L,
        maximumNodes           : 262_144L,
        maximumTableCells      : 262_144L
    ]

    private static final Map<String, String> RULES = [
        maximumSourceCharacters: 'SOURCE_LIMIT',
        maximumTotalCharacters : 'TOTAL_CHARACTERS',
        maximumNesting         : 'NESTING_LIMIT',
        maximumNodes           : 'NODE_LIMIT',
        maximumTableCells      : 'TABLE_LIMIT'
    ]

    private static Map<String, Long> readAll(MarkdownLimits limits) {
        DEFAULTS.keySet().collectEntries { name -> [(name): limits."$name"() as long] }
    }

    private static final Set<String> INT_BUDGETS = ['maximumSourceCharacters', 'maximumNesting'].toSet()

    private static Object typed(String name, long value) {
        INT_BUDGETS.contains(name) ? (Object) (value as int) : (Object) value
    }

    private static List rejectedRows() {
        def rows = []
        DEFAULTS.keySet().each { name ->
            def lowest = INT_BUDGETS.contains(name) ? Integer.MIN_VALUE as long : Long.MIN_VALUE
            [-1L, lowest].each { rows << [name, typed(name, it)] }
        }
        rows
    }

    private static List acceptedRows() {
        DEFAULTS.collectMany { name, limit -> [0L, 1L, limit].collect { [name, typed(name, it)] } }
    }

    def "keeps all five Markdown budgets independent"() {
        when:
        def limits = MarkdownLimits.builder()
                .maximumSourceCharacters(11)
                .maximumTotalCharacters(222L)
                .maximumNesting(3)
                .maximumNodes(4444L)
                .maximumTableCells(55555L)
                .build()

        then:
        def expected = [
            maximumSourceCharacters: 11L,
            maximumTotalCharacters : 222L,
            maximumNesting         : 3L,
            maximumNodes           : 4444L,
            maximumTableCells      : 55555L
        ]
        def actual = readAll(limits)
        verifyAll {
            !actual.isEmpty()
            actual.size() == expected.size()
            actual == expected
        }
    }

    def "defaults every budget when nothing is configured"() {
        when:
        def limits = MarkdownLimits.builder().build()

        then:
        def actual = readAll(limits)
        verifyAll {
            !actual.isEmpty()
            actual.size() == DEFAULTS.size()
            actual == DEFAULTS
        }
    }

    def "reads back #value for #field with every other budget left at its default"() {
        when:
        def limits = MarkdownLimits.builder()."$field"(value).build()
        def actual = readAll(limits)
        def expected = new LinkedHashMap(DEFAULTS)
        expected[field] = value

        then:
        verifyAll {
            !actual.isEmpty()
            actual.size() == expected.size()
            actual == expected
            actual[field] == value
        }

        where:
        [field, value] << acceptedRows()
    }

    def "accepts #field one above its default without changing the other budgets"() {
        given:
        Object value = typed(field, DEFAULTS[field] + 1)
        Map<String, Long> expected = DEFAULTS + [(field): value as long]
        MarkdownLimits.Builder builder = MarkdownLimits.builder()

        when:
        MarkdownLimits limits = builder."$field"(value).build()

        then:
        readAll(limits) == expected

        where:
        field << DEFAULTS.keySet()
    }

    @ResourceLock('org.libprunus.document.rendering.MarkdownRefusal')
    def "refuses #value for #field and preserves the previously configured budgets"() {
        given:
        def builder = MarkdownLimits.builder()."$field"(typed(field, 1L))
        def before = readAll(builder.build())

        LogbackRefusalLog log = new LogbackRefusalLog(MarkdownRefusal)

        when:
        builder."$field"(value)

        then:
        thrown(IllegalArgumentException)
        def after = readAll(builder.build())
        verifyAll {
            !after.isEmpty()
            after.size() == before.size()
            after == before
            log.events() == [[Level.DEBUG, "Markdown refused: rule=${RULES[field]} stage=CONFIGURE".toString(), null]]
        }

        cleanup:
        log?.close()

        where:
        [field, value] << rejectedRows()
    }

    @ResourceLock('org.libprunus.document.rendering.MarkdownRefusal')
    def "configuration accepts a zero #field budget without a refusal event"() {
        given:
        MarkdownLimits.Builder builder = MarkdownLimits.builder()."$field"(typed(field, 1L))
        def expected = readAll(builder.build())
        expected[field] = 0L
        LogbackRefusalLog log = new LogbackRefusalLog(MarkdownRefusal)

        when:
        builder."$field"(typed(field, 0L))

        then:
        verifyAll {
            readAll(builder.build()) == expected
            log.events() == []
        }

        cleanup:
        log?.close()

        where:
        field << RULES.keySet()
    }
}
