package org.libprunus.file

import java.nio.file.Path
import org.libprunus.file.fixture.FileInspectionLimitsBuilder
import org.libprunus.file.fixture.OfficeInspectionDefaults
import org.libprunus.file.fixture.OfficeInspectionEntryPoint
import org.libprunus.file.fixture.OfficePackageFixtures
import org.libprunus.file.fixture.OfficePackageRequestBuilder
import org.libprunus.file.fixture.RefusalLog
import spock.lang.Specification
import spock.lang.TempDir

class OfficePackageDefaultDepthIntegrationSpec extends Specification {
    private static final int DEFAULT_ELEMENT_DEPTH = OfficeInspectionDefaults.ELEMENT_DEPTH
    private static final int ROOT_ELEMENT = 1
    private static final int ONE_DEEPER = 1
    private static final int ABOVE_DEFAULT = DEFAULT_ELEMENT_DEPTH + ONE_DEEPER
    private static final int BELOW_DEFAULT = DEFAULT_ELEMENT_DEPTH - ONE_DEEPER
    private static final int RAISED_DEPTH = 136
    private static final String PRIVATE_MARKER = 'private-depth-sample'

    @TempDir Path directory

    def "without a depth option a part nested exactly to the default depth is checked and one level deeper is refused"() {
        given:
        int nested = DEFAULT_ELEMENT_DEPTH - ROOT_ELEMENT + extra
        def body = ('<p>' * nested) + ('</p>' * nested)
        byte[] bytes = OfficePackageFixtures.zip(OfficePackageFixtures.withMainBody(OfficePackageFixtures.wordParts(), body))

        when:
        def result = OfficePackageRequestBuilder.inspect(directory, bytes)

        then:
        OfficePackageRequestBuilder.verdict(result) == verdict

        where:
        extra      || verdict
        0          || 'CHECKED'
        ONE_DEEPER || 'XML_STRUCTURE'
    }

    def "an explicit depth option replaces the default in both directions"() {
        given:
        int nested = DEFAULT_ELEMENT_DEPTH
        def body = ('<p>' * nested) + ('</p>' * nested)
        byte[] bytes = OfficePackageFixtures.zip(OfficePackageFixtures.withMainBody(OfficePackageFixtures.wordParts(), body))

        expect:
        OfficePackageRequestBuilder.verdict(OfficePackageRequestBuilder.inspect(directory, bytes)) == 'XML_STRUCTURE'
        OfficePackageRequestBuilder.verdict(OfficePackageRequestBuilder.inspect(directory, bytes, [depth: DEFAULT_ELEMENT_DEPTH + ROOT_ELEMENT])) == 'CHECKED'
    }

    def "#entryPoint checks DOCX depth #depth with a configured limit of #configuredLimit and returns #expected"() {
        given:
        Path file = writePart(nestedPart(depth))
        def builder = new FileInspectionLimitsBuilder()
        if (configuredLimit != null) builder.maximumOfficeXmlDepth(configuredLimit)
        def limits = builder.build()

        when:
        String verdict = entryPoint.inspect(file, limits)

        then:
        verdict == expected

        where:
        [entryPoint, depth, configuredLimit, accepted] << depthCases()
        expected = accepted ? match(entryPoint) : (entryPoint == OfficeInspectionEntryPoint.DETECTOR ? 'TOO_COMPLEX' : 'XML_STRUCTURE')
    }

    def "#entryPoint refuses at the configured depth before parsing later malformed XML"() {
        given:
        int limit = 3
        Path file = writePart("<document xmlns=\"${OfficePackageFixtures.WORD_NAMESPACE}\"><p><p><p><${PRIVATE_MARKER}")
        def limits = new FileInspectionLimitsBuilder().maximumOfficeXmlDepth(limit).build()

        when:
        String verdict = entryPoint.inspect(file, limits)

        then:
        verdict == expected

        where:
        entryPoint                 || expected
        OfficeInspectionEntryPoint.DETECTOR        || 'TOO_COMPLEX'
        OfficeInspectionEntryPoint.PACKAGE_REQUEST || 'XML_STRUCTURE'
    }

    def "#entryPoint checks DOCX depth #depth against the default and logs only a refusal"() {
        given:
        Path file = writePart(nestedPart(depth))
        def limits = new FileInspectionLimitsBuilder().build()
        def logs = RefusalLog.capture()

        when:
        String verdict = entryPoint.inspect(file, limits)

        then:
        verifyAll {
            verdict == expected
            logs.refusals() == (accepted ? [] : ['FINE Office inspection refused: rule=xml-depth stage=part'])
            if (!accepted) assert logs.omits(PRIVATE_MARKER)
        }

        cleanup:
        logs?.close()

        where:
        [entryPoint, depth] << [OfficeInspectionEntryPoint.values().toList(), [DEFAULT_ELEMENT_DEPTH, ABOVE_DEFAULT]].combinations()
        accepted = depth == DEFAULT_ELEMENT_DEPTH
        expected = accepted ? match(entryPoint) : (entryPoint == OfficeInspectionEntryPoint.DETECTOR ? 'TOO_COMPLEX' : 'XML_STRUCTURE')
    }

    def "#entryPoint refuses #rule with a closed result and a single redacted debug line"() {
        given:
        Path file = writePart(xml)
        def limits = new FileInspectionLimitsBuilder().maximumOfficeXmlDepth(ABOVE_DEFAULT).build()
        def logs = RefusalLog.capture()

        when:
        String verdict = entryPoint.inspect(file, limits)

        then:
        verifyAll {
            verdict == (entryPoint == OfficeInspectionEntryPoint.DETECTOR ? 'MISMATCH' : refusal)
            logs.refusals() == ["FINE Office inspection refused: rule=${rule} stage=part".toString()]
            logs.omits(PRIVATE_MARKER)
        }

        cleanup:
        logs?.close()

        where:
        [entryPoint, rule, xml, refusal] << xmlRefusals()
    }

    def "the log capture receives a real System Logger debug event"() {
        given:
        def logs = RefusalLog.capture()
        String probe = 'Office inspection refused: rule=probe stage=test'

        when:
        System.getLogger(FileInspectionRefusalLog.name).log(System.Logger.Level.DEBUG, probe)

        then:
        logs.refusals() == ["FINE ${probe}".toString()]

        cleanup:
        logs?.close()
    }

    private static List<List> depthCases() {
        OfficeInspectionEntryPoint.values().toList().collectMany { entry ->
            [[entry, DEFAULT_ELEMENT_DEPTH, null, true], [entry, ABOVE_DEFAULT, null, false],
             [entry, BELOW_DEFAULT, BELOW_DEFAULT, true], [entry, DEFAULT_ELEMENT_DEPTH, BELOW_DEFAULT, false],
             [entry, RAISED_DEPTH, RAISED_DEPTH, true], [entry, RAISED_DEPTH + ONE_DEEPER, RAISED_DEPTH, false]]
        }
    }

    private static List<List> xmlRefusals() {
        OfficeInspectionEntryPoint.values().toList().collectMany { entry ->
            String start = "<document xmlns=\"${OfficePackageFixtures.WORD_NAMESPACE}\">"
            [[entry, 'dtd', "<!DOCTYPE ${PRIVATE_MARKER}>${start}</document>", 'XML_DTD_FORBIDDEN'],
             [entry, 'dtd', "<!DOCTYPE document SYSTEM 'urn:${PRIVATE_MARKER}'>${start}</document>", 'XML_DTD_FORBIDDEN'],
             [entry, 'entity', "${start}&${PRIVATE_MARKER};</document>", 'XML_UNREADABLE'],
             [entry, 'xinclude', "${start}<include xmlns=\"http://www.w3.org/2001/XInclude\" href=\"${PRIVATE_MARKER}\"/></document>", 'XML_UNREADABLE'],
             [entry, 'malformed-xml', "${start}<${PRIVATE_MARKER}></document>", 'XML_UNREADABLE']]
        }
    }

    private static String nestedPart(int depth) {
        int nested = depth - ROOT_ELEMENT
        "<document xmlns=\"${OfficePackageFixtures.WORD_NAMESPACE}\">" +
                ('<p>' * nested) + PRIVATE_MARKER + ('</p>' * nested) + '</document>'
    }

    private Path writePart(String xml) {
        def parts = OfficePackageFixtures.wordParts()
        parts[OfficePackageFixtures.MAIN_PART] = OfficePackageFixtures.utf8(xml)
        OfficePackageFixtures.write(directory, "${PRIVATE_MARKER}.docx", OfficePackageFixtures.zip(parts))
    }

    private static String match(OfficeInspectionEntryPoint entryPoint) {
        entryPoint == OfficeInspectionEntryPoint.DETECTOR ? 'MATCH' : 'CHECKED'
    }
}
