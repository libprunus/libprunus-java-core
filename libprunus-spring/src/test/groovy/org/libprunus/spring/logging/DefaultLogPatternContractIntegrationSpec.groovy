package org.libprunus.spring.logging

import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.encoder.PatternLayoutEncoder
import ch.qos.logback.classic.joran.JoranConfigurator
import javax.xml.parsers.DocumentBuilderFactory
import spock.lang.Specification
import spock.lang.TempDir

class DefaultLogPatternContractIntegrationSpec extends Specification {

    static final String DEFAULTS_RESOURCE = '/org/springframework/boot/logging/logback/defaults.xml'
    static final String MESSAGE_SEGMENT = ' %m%n${LOG_EXCEPTION_CONVERSION_WORD:-%wEx}'

    static final String EXPECTED_CONSOLE_APPENDER = '''\
<included>
<appender name="CONSOLE" class="ch.qos.logback.core.ConsoleAppender">
<filter class="ch.qos.logback.classic.filter.ThresholdFilter">
<level>${CONSOLE_LOG_THRESHOLD}</level>
</filter>
<encoder>
<pattern>${CONSOLE_LOG_PATTERN}</pattern>
<charset>${CONSOLE_LOG_CHARSET}</charset>
</encoder>
</appender>
</included>'''

    static final String EXPECTED_FILE_APPENDER = '''\
<included>
<appender name="FILE" class="ch.qos.logback.core.rolling.RollingFileAppender">
<filter class="ch.qos.logback.classic.filter.ThresholdFilter">
<level>${FILE_LOG_THRESHOLD}</level>
</filter>
<encoder>
<pattern>${FILE_LOG_PATTERN}</pattern>
<charset>${FILE_LOG_CHARSET}</charset>
</encoder>
<file>${LOG_FILE}</file>
<rollingPolicy class="ch.qos.logback.core.rolling.SizeAndTimeBasedRollingPolicy">
<fileNamePattern>${LOGBACK_ROLLINGPOLICY_FILE_NAME_PATTERN:-${LOG_FILE}.%d{yyyy-MM-dd}.%i.gz}</fileNamePattern>
<cleanHistoryOnStart>${LOGBACK_ROLLINGPOLICY_CLEAN_HISTORY_ON_START:-false}</cleanHistoryOnStart>
<maxFileSize>${LOGBACK_ROLLINGPOLICY_MAX_FILE_SIZE:-10MB}</maxFileSize>
<totalSizeCap>${LOGBACK_ROLLINGPOLICY_TOTAL_SIZE_CAP:-0}</totalSizeCap>
<maxHistory>${LOGBACK_ROLLINGPOLICY_MAX_HISTORY:-7}</maxHistory>
</rollingPolicy>
</appender>
</included>'''

    @TempDir
    File tempDir

    def "Spring Boot's default #patternName ends at the %m anchor and carries no key-value or MDC converter"() {
        when:
        def raw = propertyValue(propertiesOf(DEFAULTS_RESOURCE), patternName)
        def pattern = stripDefault(raw, patternName)

        then:
        pattern.endsWith(MESSAGE_SEGMENT)
        !pattern.contains('%kvp')
        !pattern.contains('%mdc')
        !pattern.contains('%X')

        where:
        patternName << ['CONSOLE_LOG_PATTERN', 'FILE_LOG_PATTERN']
    }

    def "the default #patternName is derived from Spring Boot's own defaults.xml, not a hand-copied constant"() {
        when:
        def raw = propertyValue(propertiesOf(DEFAULTS_RESOURCE), patternName)

        then:
        raw.startsWith('${' + patternName + ':-')
        raw.endsWith('}')
        stripDefault(raw, patternName).startsWith('%')

        where:
        patternName << ['CONSOLE_LOG_PATTERN', 'FILE_LOG_PATTERN']
    }

    def "the #position fragment overrides only the two pattern properties, each Spring Boot's default plus %kvp"() {
        given:
        def defaults = propertiesOf(DEFAULTS_RESOURCE)

        when:
        def props = propertiesOf(fragment)

        then:
        props.size() == 2
        props*.name as Set == ['CONSOLE_LOG_PATTERN', 'FILE_LOG_PATTERN'] as Set
        props.every { it.value.contains(anchor) }
        props.every {
            def raw = propertyValue(defaults, it.name)
            it.value.replace(kvp, '') == stripDefault(raw, it.name)
        }

        where:
        position | fragment                                               | anchor       | kvp
        'after'  | '/org/libprunus/spring/logging/logback/kvp-after.xml'  | ' %m %kvp%n' | ' %kvp'
        'before' | '/org/libprunus/spring/logging/logback/kvp-before.xml' | '%kvp %m%n'  | '%kvp '
    }

    def "a libprunus override of CONSOLE_LOG_PATTERN is honored by Spring Boot's own console-appender"() {
        expect:
        loadedPattern('<property name="CONSOLE_LOG_PATTERN" value="LIBPRUNUS-OVERRIDE %kvp"/>',
                'org/springframework/boot/logging/logback/console-appender.xml', 'CONSOLE') == 'LIBPRUNUS-OVERRIDE %kvp'
    }

    def "a libprunus override of FILE_LOG_PATTERN is honored by Spring Boot's own file-appender"() {
        expect:
        loadedPattern('<property name="FILE_LOG_PATTERN" value="LIBPRUNUS-OVERRIDE %kvp"/>',
                'org/springframework/boot/logging/logback/file-appender.xml', 'FILE') == 'LIBPRUNUS-OVERRIDE %kvp'
    }

    def "Spring Boot's #name-appender keeps its structure, so the pattern override still drives the official appender"() {
        expect:
        structureOf(resource) == expected

        where:
        name      | resource                                                          || expected
        'console' | '/org/springframework/boot/logging/logback/console-appender.xml' || EXPECTED_CONSOLE_APPENDER
        'file'    | '/org/springframework/boot/logging/logback/file-appender.xml'    || EXPECTED_FILE_APPENDER
    }

    def "the #fragmentName fragment resolves #appenderName to Spring Boot's default plus %kvp"() {
        when:
        def official = loadedPattern('', appenderResource, appenderName)
        def ours = loadedPattern("<include resource=\"$fragmentResource\"/>", appenderResource, appenderName)

        then:
        ours.replace(kvp, '') == official
        ours != official

        where:
        fragmentName | fragmentResource                                      | appenderResource                                                | appenderName | kvp
        'kvp-after'  | 'org/libprunus/spring/logging/logback/kvp-after.xml'  | 'org/springframework/boot/logging/logback/console-appender.xml' | 'CONSOLE'    | ' %kvp'
        'kvp-after'  | 'org/libprunus/spring/logging/logback/kvp-after.xml'  | 'org/springframework/boot/logging/logback/file-appender.xml'    | 'FILE'       | ' %kvp'
        'kvp-before' | 'org/libprunus/spring/logging/logback/kvp-before.xml' | 'org/springframework/boot/logging/logback/console-appender.xml' | 'CONSOLE'    | '%kvp '
        'kvp-before' | 'org/libprunus/spring/logging/logback/kvp-before.xml' | 'org/springframework/boot/logging/logback/file-appender.xml'    | 'FILE'       | '%kvp '
    }

    private List<Map<String, String>> propertiesOf(String resource) {
        def stream = getClass().getResourceAsStream(resource)
        assert stream != null: "resource must be on the classpath: $resource"
        stream.withCloseable {
            def factory = DocumentBuilderFactory.newInstance()
            factory.setFeature('http://apache.org/xml/features/disallow-doctype-decl', true)
            def nodes = factory.newDocumentBuilder().parse(it).getElementsByTagName('property')
            (0..<nodes.length).collect { index ->
                def element = nodes.item(index)
                [name: element.getAttribute('name'), value: element.getAttribute('value')]
            }
        }
    }

    private static String propertyValue(List<Map<String, String>> properties, String patternName) {
        def matches = properties.findAll { it.name == patternName }
        assert matches.size() == 1: "$DEFAULTS_RESOURCE must declare exactly one $patternName property"
        matches[0].value
    }

    private static String stripDefault(String raw, String patternName) {
        def wrapper = '${' + patternName + ':-'
        raw.substring(wrapper.length(), raw.length() - 1)
    }

    private String structureOf(String resource) {
        def stream = getClass().getResourceAsStream(resource)
        assert stream != null: "resource must be on the classpath: $resource"
        stream.text
                .replaceAll('(?s)<!--.*?-->', '')
                .replaceAll('(?s)<\\?xml.*?\\?>', '')
                .readLines()
                .collect { it.trim() }
                .findAll { it }
                .join('\n')
    }

    private String loadedPattern(String prelude, String appenderResource, String appenderName) {
        def logFile = new File(tempDir, 'probe.log').absolutePath
        def config = """
<configuration>
    <property name="LOG_FILE" value="${logFile}"/>
    <include resource="org/springframework/boot/logging/logback/defaults.xml"/>
    ${prelude}
    <include resource="${appenderResource}"/>
    <root level="INFO">
        <appender-ref ref="${appenderName}"/>
    </root>
</configuration>
"""
        def context = new LoggerContext()
        def configurator = new JoranConfigurator()
        configurator.context = context
        try {
            configurator.doConfigure(new ByteArrayInputStream(config.bytes))
            return (context.getLogger('ROOT').getAppender(appenderName).encoder as PatternLayoutEncoder).pattern
        } finally {
            context.stop()
        }
    }
}
