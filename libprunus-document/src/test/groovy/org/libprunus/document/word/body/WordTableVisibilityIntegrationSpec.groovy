package org.libprunus.document.word.body

import static org.libprunus.document.word.body.fixture.BodyPackages.containing
import static org.libprunus.document.word.body.fixture.BodyPackages.paragraph

import org.libprunus.document.word.fixture.WordLimitsBuilder
import spock.lang.Specification

class WordTableVisibilityIntegrationSpec extends Specification {
    def 'explicit column band width and look flags control which cells contribute text without changing their separators'() {
        given:
        def style = tableStyle('band2Vert', '<w:vanish/>')
        def table = """<w:tbl><w:tblPr><w:tblStyle w:val='Selection'/>
            <w:tblStyleColBandSize w:val='2'/>${look}</w:tblPr>
            <w:tr>${['North', 'East', 'South', 'West'].collect { cell(it) }.join()}</w:tr></w:tbl>"""

        when:
        def result = read(table, style)

        then:
        result == expected

        where:
        look                                         || expected
        '<w:tblLook w:val="0000"/>'                  || new WordBodyReading.Read('North\tEast\t\t')
        '<w:tblLook w:val="0400"/>'                  || new WordBodyReading.Read('North\tEast\tSouth\tWest')
        '<w:tblLook w:val="0400" w:noVBand="off"/>'  || new WordBodyReading.Read('North\tEast\t\t')
        '<w:tblLook w:val="ZZ"/>'                    || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
    }

    def 'a cell condition can resolve uncertain last-column visibility before body text is released'() {
        given:
        def style = tableStyle('lastCol', '<w:vanish/>')
        def table = """<w:tbl><w:tblPr><w:tblStyle w:val='Selection'/><w:tblLook w:lastColumn='1'/></w:tblPr>
            <w:tblGrid><w:gridCol/><w:gridCol/></w:tblGrid>
            <w:tr>${cell('East', properties)}</w:tr></w:tbl>"""

        when:
        def result = read(paragraph('Inventory') + table, style)

        then:
        result == expected

        where:
        properties                                       || expected
        ''                                               || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        '<w:cnfStyle w:lastColumn="0"/>'                  || new WordBodyReading.Read('Inventory\n\nEast')
        '<w:cnfStyle w:val="000000000000"/>'              || new WordBodyReading.Read('Inventory\n\nEast')
        '<w:cnfStyle w:val="000100000000" w:lastColumn="0"/>' || new WordBodyReading.Read('Inventory\n\nEast')
        '<w:cnfStyle w:val="0"/>'                        || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
    }

    def 'the effective table corner ignores deleted rows and honors the cell override over the row override'() {
        given:
        def style = tableStyle(condition, '<w:vanish/>')
        def table = """<w:tbl><w:tblPr><w:tblStyle w:val='Selection'/>
            <w:tblLook w:firstRow='1' w:lastRow='1' w:firstColumn='1' w:lastColumn='1'/></w:tblPr>
            <w:tblGrid><w:gridCol/><w:gridCol/></w:tblGrid>
            <w:tr><w:trPr><w:del/></w:trPr>${cell('Removed')}${cell('Removed')}</w:tr>
            <w:tr><w:trPr>${rowConditions}</w:trPr>${cell('North', cellConditions)}${cell('East')}</w:tr>
            <w:tr>${cell('South')}${cell('West')}</w:tr></w:tbl>"""

        when:
        def result = read(table, style)

        then:
        result == new WordBodyReading.Read(expected)

        where:
        condition | rowConditions                                  | cellConditions                                 || expected
        'nwCell'  | ''                                             | ''                                             || '\tEast\nSouth\tWest'
        'neCell'  | ''                                             | ''                                             || 'North\t\nSouth\tWest'
        'swCell'  | ''                                             | ''                                             || 'North\tEast\n\tWest'
        'seCell'  | ''                                             | ''                                             || 'North\tEast\nSouth\t'
        'nwCell'  | '<w:cnfStyle w:firstRowFirstColumn="1"/>'      | '<w:cnfStyle w:firstRowFirstColumn="0"/>'     || 'North\t\nSouth\tWest'
    }

    def 'horizontal and vertical merge continuations share the visibility of the covered rectangle'() {
        given:
        def style = tableStyle('seCell', '<w:vanish/>')
        def table = """<w:tbl><w:tblPr><w:tblStyle w:val='Selection'/>
            <w:tblLook w:lastRow='1' w:lastColumn='1'/></w:tblPr>
            <w:tblGrid><w:gridCol/><w:gridCol/><w:gridCol/></w:tblGrid>
            <w:tr>${cell('North')}${cell('East', '<w:hMerge w:val="restart"/><w:vMerge w:val="restart"/>')}
            ${cell('Tail', '<w:hMerge/><w:vMerge w:val="restart"/>')}</w:tr>
            <w:tr>${cell('South')}${cell('West', '<w:hMerge w:val="restart"/><w:vMerge/>')}
            ${cell('Tail', lastCell)}</w:tr></w:tbl>"""

        when:
        def result = read(table, style)

        then:
        result == expected

        where:
        lastCell                                                       || expected
        '<w:hMerge w:val="continue"/><w:vMerge w:val="continue"/>'   || new WordBodyReading.Read('North\t\t\nSouth\t\t')
        '<w:hMerge w:val="continue"/>'                                || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        '<w:hMerge w:val="unknown"/><w:vMerge/>'                       || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
    }

    private static WordBodyReading read(String content, String styles) {
        def source = new ByteArrayInputStream(containing(content, styles))
        WordBodyText.read(source, WordLimitsBuilder.limits(), WordBodyLimits.builder().build())
    }

    private static String tableStyle(String condition, String properties) {
        """<w:style w:type='table' w:styleId='Selection'>
            <w:tblStylePr w:type='${condition}'><w:rPr>${properties}</w:rPr></w:tblStylePr></w:style>"""
    }

    private static String cell(String text, String properties = '') {
        "<w:tc><w:tcPr>${properties}</w:tcPr>${paragraph(text)}</w:tc>"
    }
}
