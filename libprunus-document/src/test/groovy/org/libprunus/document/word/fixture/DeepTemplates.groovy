package org.libprunus.document.word.fixture

final class DeepTemplates {
    static final int ELEMENT_DEPTH_LIMIT = 99
    private static final int DEPTH_OUTSIDE_CONTROLS = 5
    private static final int DEPTH_PER_CONTROL = 2

    private DeepTemplates() {}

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
