package org.libprunus.document.word.body

import static org.libprunus.document.word.body.fixture.BodyPackages.containing
import static org.libprunus.document.word.body.fixture.BodyPackages.paragraph
import static org.libprunus.document.word.body.fixture.BodyPackages.run

import org.libprunus.document.word.fixture.WordLimitsBuilder
import spock.lang.Specification

class WordEffectiveVisibilityIntegrationSpec extends Specification {
    def 'document defaults and inherited styles toggle visibility while direct formatting is absolute'() {
        given:
        def styles = '''
            <w:docDefaults><w:rPrDefault><w:rPr><w:vanish w:val="true"/></w:rPr></w:rPrDefault></w:docDefaults>
            <w:style w:type="paragraph" w:styleId="Reveal" w:default="on"><w:rPr><w:vanish w:val="1"/></w:rPr></w:style>
            <w:style w:type="paragraph" w:styleId="Inherit"><w:basedOn w:val="Reveal"/></w:style>
            <w:style w:type="paragraph" w:styleId="Hide"><w:basedOn w:val="Inherit"/><w:rPr><w:vanish/></w:rPr></w:style>
            <w:style w:type="character" w:styleId="Toggle"><w:rPr><w:vanish w:val="on"/></w:rPr></w:style>
        '''
        def text = paragraph('Default visible') +
            "<w:p><w:pPr><w:pStyle w:val='Inherit'/></w:pPr>${run('Inherited visible')}</w:p>" +
            "<w:p><w:pPr><w:pStyle w:val='Hide'/></w:pPr>${run('Inherited hidden')}" +
            styledRun('Character visible', '<w:rStyle w:val="Toggle"/>') +
            styledRun('Direct visible', '<w:vanish w:val="false"/>') +
            styledRun('Direct hidden', '<w:rStyle w:val="Toggle"/><w:vanish w:val="on"/>') + '</w:p>'

        when:
        def reading = read(text, styles)

        then:
        reading == new WordBodyReading.Read('Default visible\n\nInherited visible\n\nCharacter visibleDirect visible')
    }

    def 'ambiguous visibility yields a whole-body refusal without returning an earlier visible paragraph'() {
        given:
        def visible = paragraph('Visible before ambiguity')
        def affected = "<w:p><w:pPr><w:pStyle w:val='Selected'/></w:pPr>${candidateRun}</w:p>"

        when:
        def reading = read(visible + affected, styles)

        then:
        reading == expected

        where:
        styles                                                                                                          | candidateRun                                        || expected
        style('paragraph', 'Selected', '<w:rPr><w:vanish w:val="off"/></w:rPr>')                                          | run('Visible')                                      || new WordBodyReading.Read('Visible before ambiguity\n\nVisible')
        style('paragraph', 'Selected', '<w:basedOn w:val="Base"/>') + style('paragraph', 'Base', '<w:basedOn w:val="Selected"/>') | run('Unreleased')                          || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        style('paragraph', 'Selected', '<w:basedOn w:val="Absent"/>')                                                    | run('Unreleased')                                   || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        style('character', 'Selected', '')                                                                             | run('Unreleased')                                   || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        style('paragraph', 'Selected', '') * 2                                                                         | run('Unreleased')                                   || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        style('paragraph', 'Selected', '<w:rPr><w:vanish w:val="unknown"/></w:rPr>')                                     | run('Unreleased')                                   || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        style('paragraph', 'Selected', '')                                                                             | styledRun('Unreleased', '<w:vanish/><w:vanish/>')    || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        '<w:style w:type="paragraph"/>'                                                                              | run('Unreleased')                                   || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        '<w:style w:type="paragraph" w:styleId="Selected" w:default="1"/><w:style w:type="paragraph" w:styleId="Other" w:default="true"/>' |
            run('Unreleased') || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        style('paragraph', 'Selected', '<w:rPr><w:vanish/><w:vanish/></w:rPr>') |
            run('Unreleased') || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        style('paragraph', 'Selected', '') + style('table', 'Grid', '<w:tblStylePr w:type="firstRow"><w:rPr><w:vanish/></w:rPr></w:tblStylePr>' * 2) |
            run('Unreleased') || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
    }

    def 'selected table column bands inherit a width and apply the child column override independently'() {
        given:
        def base = style('table', 'Base', "<w:tblPr><w:tblStyleColBandSize w:val='2'/></w:tblPr>" +
            "<w:tblStylePr w:type='band2Vert'><w:rPr><w:vanish/></w:rPr></w:tblStylePr>")
        def definition = style('table', 'Grid', "<w:basedOn w:val='Base'/>" + selectedWidth)
        def grid = '<w:tblGrid>' + '<w:gridCol/>' * 3 + '</w:tblGrid>'
        def cells = ['A', 'B', 'C'].collect { "<w:tc>${paragraph(it)}</w:tc>" }.join()
        def table = "<w:tbl><w:tblPr><w:tblStyle w:val='Grid'/><w:tblLook w:noVBand='0'/></w:tblPr>${grid}<w:tr>${cells}</w:tr></w:tbl>"

        when:
        def result = read(table, base + definition)

        then:
        result == new WordBodyReading.Read(expected)

        where:
        selectedWidth                                         || expected
        ''                                                    || 'A\tB\t'
        "<w:tblPr><w:tblStyleColBandSize w:val='1'/></w:tblPr>" || 'A\t\tC'
    }

    private static WordBodyReading read(String content, String styles) {
        def source = new ByteArrayInputStream(containing(content, styles))
        WordBodyText.read(source, WordLimitsBuilder.limits(), WordBodyLimits.builder().build())
    }

    private static String style(String kind, String id, String properties) {
        "<w:style w:type='${kind}' w:styleId='${id}'>${properties}</w:style>"
    }

    private static String styledRun(String text, String properties) {
        "<w:r><w:rPr>${properties}</w:rPr><w:t>${text}</w:t></w:r>"
    }
}
