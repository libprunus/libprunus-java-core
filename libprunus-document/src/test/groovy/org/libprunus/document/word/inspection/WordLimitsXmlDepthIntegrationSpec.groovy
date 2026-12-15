package org.libprunus.document.word.inspection

import ch.qos.logback.classic.Level
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import javax.xml.parsers.SAXParser
import javax.xml.parsers.SAXParserFactory
import org.libprunus.document.DocumentRefusal
import org.libprunus.document.markdown.fixture.RefusalLog
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.inspection.fixture.DeepTemplates
import org.libprunus.document.word.template.WordFill
import org.xml.sax.Parser
import org.xml.sax.SAXNotRecognizedException
import org.xml.sax.XMLReader
import spock.lang.ResourceLock
import spock.lang.Specification

class WordLimitsXmlDepthIntegrationSpec extends Specification {
    private static final int HIGH_PLATFORM_DEPTH = 256
    private static final int LOW_PLATFORM_DEPTH = 100
    private static final int WORD_DEFAULT_DEPTH_CAP = 128
    private static final int PROBE_TIMEOUT_SECONDS = 20
    private static final String FALLBACK_RESULT_PREFIX = 'Word depth result: '
    private static final String XML_DEPTH_PROPERTY = 'jdk.xml.maxElementDepth'

    def 'Word uses the inspection depth cap for a #parserDefault parser default and honors an explicit limit'() {
        given:
        int explicitDepth = WORD_DEFAULT_DEPTH_CAP + 1
        List<String> command = probeCommand(0, [parserDefault.name(), explicitDepth.toString()], DepthFallbackProbe)

        when:
        Process child = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        boolean finished = child.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)

        then:
        assert finished : 'waiting for the Word XML depth fallback probe'
        List<String> lines = child.inputStream.readLines()
            .findAll { it.startsWith(FALLBACK_RESULT_PREFIX) }
            .collect { it.substring(FALLBACK_RESULT_PREFIX.length()) }
        def expectedLines = [reportedProperty, WORD_DEFAULT_DEPTH_CAP.toString(), explicitDepth.toString()]
        verifyAll {
            child.exitValue() == 0
            lines.size() == expectedLines.size()
            lines == expectedLines
        }

        cleanup:
        if (child?.isAlive()) {
            child.destroyForcibly()
            assert child.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS) : 'stopping the Word XML depth fallback probe'
        }

        where:
        parserDefault               || reportedProperty
        ParserDefault.UNRECOGNIZED  || 'unrecognized'
        ParserDefault.UNBOUNDED     || '0'
    }

    def 'Word uses XML inspection depth #expectedDepth under platform limit #platformDepth'() {
        given:
        List<String> command = probeCommand(platformDepth, selectedDepth == null ? [] : [selectedDepth.toString()])

        when:
        Process child = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        boolean finished = child.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)

        then:
        assert finished : 'waiting for the Word XML depth probe'
        List<String> lines = child.inputStream.readLines()
        verifyAll {
            child.exitValue() == 0
            lines == [platformDepth.toString(), expectedDepth.toString(), WORD_DEFAULT_DEPTH_CAP.toString()]
        }

        cleanup:
        if (child?.isAlive()) {
            child.destroyForcibly()
            assert child.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS) : 'stopping the Word XML depth probe'
        }

        where:
        platformDepth       | selectedDepth              || expectedDepth
        LOW_PLATFORM_DEPTH  | null                       || LOW_PLATFORM_DEPTH
        HIGH_PLATFORM_DEPTH | null                       || WORD_DEFAULT_DEPTH_CAP
        HIGH_PLATFORM_DEPTH | WORD_DEFAULT_DEPTH_CAP + 1 || WORD_DEFAULT_DEPTH_CAP + 1
        HIGH_PLATFORM_DEPTH | WORD_DEFAULT_DEPTH_CAP - 1 || WORD_DEFAULT_DEPTH_CAP - 1
    }

    def 'Word fill accepts a template deeper than the default cap only with a raised inspection limit (#raised)'() {
        given:
        int depth = WORD_DEFAULT_DEPTH_CAP + 1
        String marker = 'Deep text'
        byte[] template = DeepTemplates.reachingElementDepth(depth, marker)
        List<String> arguments = raised ? ['--fill', depth.toString()] : ['--fill']
        List<String> command = probeCommand(HIGH_PLATFORM_DEPTH, arguments)

        when:
        Process child = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        child.outputStream.withCloseable { it.write(template) }
        boolean finished = child.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)

        then:
        assert finished : 'waiting for the Word XML depth probe'
        List<String> lines = child.inputStream.readLines()
        verifyAll {
            child.exitValue() == 0
            lines.size() == 2
            lines.first() == (raised ? WordFill.Filled.simpleName : WordRejection.TOO_COMPLEX.name())
            if (raised) {
                byte[] output = Base64.decoder.decode(lines.last())
                String xml = OutputPackage.documentXml(output)
                xml.contains('<w:t>' + marker + '</w:t>')
                xml.contains('<w:t>Intro</w:t>')
            } else {
                lines.last().isEmpty()
            }
        }

        cleanup:
        if (child?.isAlive()) {
            child.destroyForcibly()
            assert child.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS) : 'stopping the Word XML depth probe'
        }

        where:
        raised << [false, true]
    }

    private static List<String> probeCommand(
            int platformDepth, List<String> arguments, Class<?> probe = WordLimitsXmlDepthProbe) {
        Set<String> classpath = System.getProperty('java.class.path').split(File.pathSeparator).toList().toSet()
        for (ClassLoader loader = probe.classLoader; loader != null; loader = loader.parent) {
            if (loader instanceof URLClassLoader) {
                classpath.addAll(loader.URLs.findAll { it.protocol == 'file' }.collect {
                    Path.of(it.toURI()).toString()
                })
            }
        }
        [
            Path.of(System.getProperty('java.home'), 'bin', 'java').toString(),
            "-D${XML_DEPTH_PROPERTY}=${platformDepth}".toString(),
            '-cp',
            classpath.join(File.pathSeparator),
            probe.name
        ] + arguments
    }

    @ResourceLock('org.libprunus.document')
    def 'a nonpositive Word XML depth is refused with one redacted DEBUG event'() {
        given:
        RefusalLog log = new RefusalLog()

        when:
        WordLimitsBuilder.limits(maximumOfficeXmlDepth: depth)

        then:
        thrown(IllegalArgumentException)
        verifyAll {
            log.events() == [[DocumentRefusal.name, Level.DEBUG, 'Document refused: rule=WORD_XML_DEPTH stage=CONFIGURE', null]]
        }

        cleanup:
        log?.close()

        where:
        depth << [0, -1]
    }

    private enum ParserDefault {
        UNRECOGNIZED, UNBOUNDED
    }

    static class DepthFallbackProbe {
        static void main(String[] arguments) {
            if (ParserDefault.valueOf(arguments[0]) == ParserDefault.UNRECOGNIZED) {
                System.setProperty(SAXParserFactory.name, UnrecognizedDepthParserFactory.name)
            }
            def parser = SAXParserFactory.newInstance().newSAXParser()
            try {
                report(parser.getProperty(XML_DEPTH_PROPERTY))
            } catch (SAXNotRecognizedException ignored) {
                report('unrecognized')
            }
            report(WordLimitsBuilder.limits().maximumOfficeXmlDepth())
            def explicitLimits = WordLimitsBuilder.limits(maximumOfficeXmlDepth: Integer.parseInt(arguments[1]))
            report(explicitLimits.maximumOfficeXmlDepth())
        }

        private static void report(Object value) {
            println(FALLBACK_RESULT_PREFIX + value)
        }
    }

    static class UnrecognizedDepthParserFactory extends SAXParserFactory {
        private final SAXParserFactory delegate = SAXParserFactory.newDefaultInstance()

        @Override
        SAXParser newSAXParser() {
            def parser = delegate.newSAXParser()
            new SAXParser() {
                @Override
                Parser getParser() { parser.getParser() }

                @Override
                XMLReader getXMLReader() { parser.getXMLReader() }

                @Override
                boolean isNamespaceAware() { parser.isNamespaceAware() }

                @Override
                boolean isValidating() { parser.isValidating() }

                @Override
                void setProperty(String name, Object value) { parser.setProperty(name, value) }

                @Override
                Object getProperty(String name) {
                    if (name == XML_DEPTH_PROPERTY) {
                        throw new SAXNotRecognizedException(name)
                    }
                    parser.getProperty(name)
                }
            }
        }

        @Override
        void setFeature(String name, boolean value) { delegate.setFeature(name, value) }

        @Override
        boolean getFeature(String name) { delegate.getFeature(name) }
    }
}
