package org.libprunus.document.word.inspection.fixture

import javax.xml.parsers.SAXParserFactory
import org.libprunus.document.word.fixture.SentinelXml
import org.libprunus.document.word.fixture.WordTemplateBuilder

final class DeepTemplates {
    static final int PARSER_DEPTH_CEILING = parserDepthCeiling()
    static final int FILE_DEFAULT_ELEMENT_DEPTH = 128
    private static final int DEPTH_OUTSIDE_CONTROLS = 5
    private static final int DEPTH_PER_CONTROL = 2

    private DeepTemplates() {}

    private static int parserDepthCeiling() {
        int ceiling = Integer.parseInt(SAXParserFactory.newInstance().newSAXParser().getProperty('jdk.xml.maxElementDepth').toString())
        if (ceiling <= 0) throw new IllegalStateException('The platform XML parser has no element depth limit')
        ceiling
    }

    // The nesting is written as one string, never through a recursive build.
    static byte[] nestedControls(int depth, String text) {
        String raw = '<w:sdt><w:sdtContent>' * depth +
                '<w:p><w:r><w:t>' + text + '</w:t></w:r></w:p>' +
                '</w:sdtContent></w:sdt>' * depth
        SentinelXml.replaceParagraph(WordTemplateBuilder.template().paragraph('Intro').paragraph(SentinelXml.SENTINEL).build(), raw)
    }

    static byte[] reachingElementDepth(int elementDepth, String text) {
        int remainder = elementDepth - DEPTH_OUTSIDE_CONTROLS
        int controls = remainder.intdiv(DEPTH_PER_CONTROL)
        boolean wrapped = remainder % DEPTH_PER_CONTROL == 1
        String run = '<w:r><w:t>' + text + '</w:t></w:r>'
        String raw = '<w:sdt><w:sdtContent>' * controls +
                '<w:p>' + (wrapped ? '<w:smartTag w:uri="urn:example:section" w:element="place">' + run + '</w:smartTag>' : run) + '</w:p>' +
                '</w:sdtContent></w:sdt>' * controls
        SentinelXml.replaceParagraph(WordTemplateBuilder.template().paragraph('Intro').paragraph(SentinelXml.SENTINEL).build(), raw)
    }
}
