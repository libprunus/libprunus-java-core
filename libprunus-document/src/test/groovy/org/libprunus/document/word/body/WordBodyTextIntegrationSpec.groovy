package org.libprunus.document.word.body

import static org.libprunus.document.word.body.fixture.BodyPackages.*

import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.inspection.WordRejection
import spock.lang.Specification

class WordBodyTextIntegrationSpec extends Specification {
    private static WordBodyReading read(String content, WordBodyLimits.Builder limits = WordBodyLimits.builder()) {
        WordBodyText.read(new ByteArrayInputStream(containing(content)), WordLimitsBuilder.limits(), limits.build())
    }

    def 'accepted revisions merge deleted paragraph marks and skip removed rows before separating cells'() {
        given:
        String deletion = '<w:pPr><w:rPr><w:del/></w:rPr></w:pPr>'
        String first = "<w:p>${deletion}${run('A')}</w:p><w:p>${deletion}<w:ins>${run('B')}</w:ins></w:p>"
        String cells = "<w:tc>${paragraph('X')}</w:tc><w:tc><w:p/></w:tc><w:tc>${paragraph('Y')}</w:tc>"
        String table = "<w:tbl><w:tr><w:trPr><w:del/></w:trPr>${cells}</w:tr><w:tr><w:trPr><w:ins/></w:trPr>${cells}</w:tr></w:tbl>"

        expect:
        read(first + paragraph('C') + table) == new WordBodyReading.Read('ABC\n\nX\t\tY')
    }

    def 'only the selected alternate branch and visible field results contribute text'() {
        given:
        String branch = "<mc:AlternateContent><mc:Choice Requires='extra'>${run('other')}</mc:Choice><mc:Choice Requires='w'>${run('selected')}</mc:Choice><mc:Fallback>${run('fallback')}</mc:Fallback></mc:AlternateContent>"
        String hidden = '<w:r><w:rPr><w:vanish/></w:rPr><w:t>hidden</w:t></w:r>'
        String nested = field('begin') + run('instruction') + field('end')
        String content = "<w:p>${field('begin')}${run('instruction')}</w:p><w:p>${field('separate')}${branch}${nested}${hidden}${field('end')}</w:p>"

        expect:
        read(content) == new WordBodyReading.Read('selected')
    }

    def 'conditional table style uses the first retained row and honors a paragraph override'() {
        given:
        String style = "<w:style w:type='table' w:styleId='Grid'><w:tblStylePr w:type='firstRow'><w:rPr><w:vanish/></w:rPr></w:tblStylePr></w:style>"
        String properties = "<w:tblPr><w:tblStyle w:val='Grid'/><w:tblLook w:firstRow='1'/></w:tblPr>"
        String removed = "<w:tr><w:trPr><w:del/></w:trPr><w:tc>${paragraph('Removed')}</w:tc></w:tr>"
        String first = "<w:tr><w:tc>${paragraph('Hidden')}<w:p><w:pPr><w:cnfStyle w:firstRow='0'/></w:pPr>${run('Shown')}</w:p></w:tc></w:tr>"
        String last = "<w:tr><w:tc>${paragraph('Last')}</w:tc></w:tr>"
        byte[] template = containing("<w:tbl>${properties}${removed}${first}${last}</w:tbl>", style)

        expect:
        WordBodyText.read(new ByteArrayInputStream(template), WordLimitsBuilder.limits(), WordBodyLimits.builder().build()) ==
                new WordBodyReading.Read('Shown\nLast')
    }

    def 'a merged corner overrides the whole table and boundary row, including a vertical continuation'() {
        given:
        String style = "<w:style w:type='table' w:styleId='Grid'>" +
            "<w:tblStylePr w:type='wholeTable'><w:rPr><w:vanish/></w:rPr></w:tblStylePr>" +
            "<w:tblStylePr w:type='firstRow'><w:rPr><w:vanish/></w:rPr></w:tblStylePr>" +
            "<w:tblStylePr w:type='neCell'><w:rPr><w:vanish w:val='0'/></w:rPr></w:tblStylePr></w:style>"
        String props = "<w:tblPr><w:tblStyle w:val='Grid'/><w:tblLook w:firstRow='1' w:lastColumn='1'/></w:tblPr>"
        String grid = '<w:tblGrid><w:gridCol/><w:gridCol/></w:tblGrid>'
        String first = "<w:tc><w:tcPr><w:gridSpan w:val='2'/><w:vMerge w:val='restart'/></w:tcPr>" + paragraph('A') + '</w:tc>'
        String last = "<w:tc><w:tcPr><w:gridSpan w:val='2'/><w:vMerge/></w:tcPr>" + paragraph('B') + '</w:tc>'
        def bytes = containing("<w:tbl>${props}${grid}<w:tr>${first}</w:tr><w:tr>${last}</w:tr></w:tbl>", style)

        expect:
        WordBodyText.read(new ByteArrayInputStream(bytes), WordLimitsBuilder.limits(), WordBodyLimits.builder().build()) ==
            new WordBodyReading.Read('A\nB')
    }

    def 'a table inherits its row band width from the selected base style'() {
        given:
        String styles = "<w:style w:type='table' w:styleId='Base'><w:tblPr><w:tblStyleRowBandSize w:val='2'/></w:tblPr></w:style>" +
            "<w:style w:type='table' w:styleId='Grid'><w:basedOn w:val='Base'/>" +
            "<w:tblStylePr w:type='band2Horz'><w:rPr><w:vanish/></w:rPr></w:tblStylePr></w:style>"
        String rows = ['A','B','C'].collect { "<w:tr><w:tc>${paragraph(it)}</w:tc></w:tr>" }.join()
        def bytes = containing("<w:tbl><w:tblPr><w:tblStyle w:val='Grid'/></w:tblPr>${rows}</w:tbl>", styles)

        expect:
        WordBodyText.read(new ByteArrayInputStream(bytes), WordLimitsBuilder.limits(), WordBodyLimits.builder().build()) ==
            new WordBodyReading.Read('A\nB\n')
    }

    def 'an inherited numbering level hides text and an instance override restores it'() {
        given:
        String definitions = "<w:abstractNum w:abstractNumId='0'><w:lvl w:ilvl='0'><w:rPr><w:vanish/></w:rPr></w:lvl></w:abstractNum>"
        String numbers = definitions + "<w:num w:numId='1'><w:abstractNumId w:val='0'/></w:num>" +
                "<w:num w:numId='2'><w:abstractNumId w:val='0'/><w:lvlOverride w:ilvl='0'><w:lvl w:ilvl='0'><w:rPr><w:vanish w:val='off'/></w:rPr></w:lvl></w:lvlOverride></w:num>"
        String style = "<w:style w:type='paragraph' w:styleId='Numbered'><w:pPr><w:numPr><w:numId w:val='1'/></w:numPr></w:pPr></w:style>"
        String inherited = "<w:pStyle w:val='Numbered'/>"
        String hidden = "<w:p><w:pPr>${inherited}</w:pPr>${run('Hidden')}</w:p>"
        String visible = "<w:p><w:pPr>${inherited}<w:numPr><w:numId w:val='2'/></w:numPr></w:pPr>${run('Visible')}</w:p>"
        byte[] template = containing(hidden + visible, style, numbers)

        expect:
        WordBodyText.read(new ByteArrayInputStream(template), WordLimitsBuilder.limits(), WordBodyLimits.builder().build()) ==
                new WordBodyReading.Read('Visible')
    }

    def 'an unprovable structure or style refuses the whole reading after a visible paragraph'() {
        expect:
        read(paragraph('Before') + fragment) == new WordBodyReading.Refused(reason)

        where:
        fragment                                                                                             || reason
        "<w:p>${field('separate')}</w:p>"                                                                    || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        "<w:p><w:r><w:t>Before</w:t><w:rPr><w:vanish/></w:rPr></w:r></w:p>"                                 || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        "<w:tbl><w:tr><w:tc><w:tcPr><w:cellMerge/></w:tcPr>${paragraph('After')}</w:tc></w:tr></w:tbl>" || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        "<w:p>${field('begin')}</w:p>"                                                                       || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        '<w:p><w:pPr><w:rPr><w:del/></w:rPr></w:pPr></w:p>'                                                 || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        '<w:p><w:pPr><w:rPr><w:moveTo/></w:rPr></w:pPr></w:p>'                                              || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        "<w:p>${field('end')}</w:p>"                                                                          || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        "<w:p>${field('unknown')}</w:p>"                                                                      || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        "<w:p>${field('begin')}${field('separate')}${field('separate')}${field('end')}</w:p>"                  || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        '<w:p><w:drawing/></w:p>'                                                                             || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        '<w:p><w:r><w:object/><w:unknown/></w:r></w:p>'                                                        || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        '<w:p><w:r><w:t><w:t>Unreleased</w:t></w:t></w:r></w:p>'                                               || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        '<w:p><w:pPr><w:rPr><w:del/></w:rPr></w:pPr></w:p><w:tbl/>'                                           || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        '<mc:AlternateContent><mc:Choice Requires="extra"><w:p/></mc:Choice></mc:AlternateContent>'          || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        '<mc:AlternateContent><mc:Choice Requires="absent"><w:p/></mc:Choice></mc:AlternateContent>'         || WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE
        "<w:p><w:pPr><w:pStyle w:val='Missing'/></w:pPr>${run('After')}</w:p>"                              || WordBodyRefusal.VISIBILITY_UNDETERMINED
    }

    def 'body text retains recognized line breaks and ignores pagination and field instructions'() {
        given:
        def prefix = paragraph('First')
        def content = '<w:p><w:pPr><w:pBdr/></w:pPr><w:bookmarkStart w:id="0" w:name="Anchor"/>' +
            '<w:fldSimple w:instr="Instruction"><w:r><w:rPr><w:b/></w:rPr><w:t><![CDATA[Second]]></w:t>' +
            '<w:br/><w:t>Third</w:t><w:br w:type="page"/><w:br w:type="column"/><w:tab/>' +
            '<w:t>Fourth</w:t><w:br w:type="textWrapping"/><w:t>Fifth</w:t><w:cr/>' +
            '<w:instrText>Hidden instruction</w:instrText><w:t>Sixth</w:t></w:r></w:fldSimple>' +
            '<w:bookmarkEnd w:id="0"/></w:p><w:p><w:r><w:t/></w:r></w:p>'

        when:
        def result = read(prefix + content)

        then:
        result == new WordBodyReading.Read('First\n\nSecond\nThird\tFourth\nFifth\nSixth')
    }

    def 'the selected body admits exact depth node and UTF-8 bounds and refuses their first crossing'() {
        given:
        WordBodyLimits.Builder limits = WordBodyLimits.builder().maximumDepth(depth).maximumNodes(nodes).maximumOutputBytes(bytes)

        expect:
        read(paragraph('𐐀'), limits) == expected

        where:
        depth | nodes | bytes || expected
        3     | 4     | 4     || new WordBodyReading.Read('𐐀')
        2     | 3     | 4     || new WordBodyReading.StructureLimit(WordBodyStructureLimit.DEPTH)
        3     | 3     | 4     || new WordBodyReading.StructureLimit(WordBodyStructureLimit.NODES)
        3     | 4     | 3     || new WordBodyReading.OutputLimit()
    }

    def 'body output counts the UTF-8 width of every visible scalar and refuses the first excess byte'() {
        given:
        def text = 'Aé北𐐀'
        def limits = WordBodyLimits.builder().maximumOutputBytes(maximum)

        when:
        def result = read(paragraph(text), limits)

        then:
        result == expected

        where:
        maximum || expected
        10      || new WordBodyReading.Read('Aé北𐐀')
        9       || new WordBodyReading.OutputLimit()
    }

    def 'cancellation before package copying leaves the borrowed input unread'() {
        given:
        byte[] template = containing(paragraph('Text'))
        def input = new ByteArrayInputStream(template)
        def limits = WordBodyLimits.builder().cancelled({ true }).build()

        when:
        def result = WordBodyText.read(input, WordLimitsBuilder.limits(), limits)

        then:
        verifyAll {
            result == new WordBodyReading.Cancelled()
            input.available() == template.length
        }
    }

    def 'a package refusal reaches the body result before content traversal'() {
        given:
        def input = new ByteArrayInputStream(containing(paragraph('Text')))

        expect:
        WordBodyText.read(input, WordLimitsBuilder.limits(maximumTemplateBytes: 1), WordBodyLimits.builder().build()) ==
                new WordBodyReading.Rejected(WordRejection.TOO_LARGE)
    }

    private static WordBodyReading readWith(String content, String styles = '', String numbering = '',
            WordBodyLimits limits = WordBodyLimits.builder().build()) {
        WordBodyText.read(new ByteArrayInputStream(containing(content, styles, numbering)), WordLimitsBuilder.limits(), limits)
    }

    def 'a selector repeated inside one numbering selection withholds the whole body'() {
        given:
        String numbering = "<w:abstractNum w:abstractNumId='0'><w:lvl w:ilvl='0'/></w:abstractNum>" +
                "<w:num w:numId='1'><w:abstractNumId w:val='0'/></w:num>"
        String content = paragraph('Before') + "<w:p><w:pPr><w:numPr>${selectors}</w:numPr></w:pPr>${run('After')}</w:p>"

        when:
        def result = readWith(content, '', numbering)

        then:
        result == expected

        where:
        selectors                                                 || expected
        "<w:numId w:val='1'/><w:ilvl w:val='0'/>"                 || new WordBodyReading.Read('Before\n\nAfter')
        "<w:numId w:val='1'/><w:numId w:val='1'/>"                || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        "<w:numId w:val='1'/><w:ilvl w:val='0'/><w:ilvl w:val='0'/>" || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
    }

    def 'conflicting table look and style declarations in one table withhold the whole body'() {
        given:
        String table = "<w:tbl>${properties}<w:tr><w:tc>${paragraph('Cell')}</w:tc></w:tr></w:tbl>"

        when:
        def result = readWith(paragraph('Before') + table)

        then:
        result == expected

        where:
        properties                                                                                  || expected
        "<w:tblPr><w:tblLook w:firstRow='1'/></w:tblPr>"                                            || new WordBodyReading.Read('Before\n\nCell')
        "<w:tblPr><w:tblLook w:firstRow='1'/><w:tblLook w:firstRow='0'/></w:tblPr>"                  || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        "<w:tblPr><w:tblStyle w:val='First'/><w:tblStyle w:val='Second'/></w:tblPr>"                  || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        "<w:tblPr><w:tblStyleRowBandSize w:val='1'/><w:tblStyleRowBandSize w:val='2'/></w:tblPr>"      || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        "<w:tblPr/><w:tblPr/>"                                                                      || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
    }

    def 'a conditional format selector repeated in one paragraph scope withholds the whole body'() {
        given:
        String content = paragraph('Before') + "<w:p><w:pPr>${selectors}</w:pPr>${run('After')}</w:p>"

        when:
        def result = readWith(content)

        then:
        result == expected

        where:
        selectors                                                     || expected
        "<w:cnfStyle w:firstRow='1'/>"                                || new WordBodyReading.Read('Before\n\nAfter')
        "<w:cnfStyle w:firstRow='1'/><w:cnfStyle w:firstRow='0'/>"    || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
    }

    def 'a hidden base style hides the runs and paragraphs derived from it in the body and in table cells'() {
        given:
        String styles = "<w:style w:type='character' w:styleId='Base'><w:rPr><w:vanish/></w:rPr></w:style>" +
                "<w:style w:type='character' w:styleId='Derived'><w:basedOn w:val='Base'/></w:style>" +
                "<w:style w:type='paragraph' w:styleId='Concealed'><w:rPr><w:vanish/></w:rPr></w:style>"
        String concealed = "<w:p><w:pPr><w:pStyle w:val='Concealed'/></w:pPr>${run('Gone')}</w:p>"
        String derived = "<w:p><w:r><w:rPr><w:rStyle w:val='Derived'/></w:rPr><w:t>Hidden</w:t></w:r>${run('Shown')}</w:p>"
        String table = "<w:tbl><w:tr><w:tc>${concealed}</w:tc><w:tc>${paragraph('Kept')}</w:tc></w:tr></w:tbl>"

        when:
        def result = readWith(derived + concealed + table, styles)

        then:
        result == new WordBodyReading.Read('Shown\n\n\tKept')
    }

    def 'content controls contribute their visible content at inline and block level'() {
        given:
        String inline = "<w:p><w:sdt><w:sdtPr><w:alias w:val='Field'/></w:sdtPr><w:sdtContent>${run('Inline')}" +
                "<w:r><w:rPr><w:vanish/></w:rPr><w:t>Concealed</w:t></w:r></w:sdtContent></w:sdt></w:p>"
        String block = "<w:sdt><w:sdtPr/><w:sdtContent>${paragraph('Block')}</w:sdtContent></w:sdt>"

        when:
        def result = readWith(inline + block)

        then:
        result == new WordBodyReading.Read('Inline\n\nBlock')
    }

    def 'only the exact strict namespace of the Word kind is selected and a near match or another Office kind is refused'() {
        given:
        String content = paragraph('Before') + fragment.toString().replace('NS', namespace)

        when:
        def result = readWith(content)

        then:
        result == expected

        where:
        fragment                                                                                 | namespace                                             || expected
        "<s:p xmlns:s='NS'><s:r><s:t>Strict</s:t></s:r></s:p>"                                   | 'http://purl.oclc.org/ooxml/wordprocessingml/main'    || new WordBodyReading.Read('Before\n\nStrict')
        "<s:p xmlns:s='NS'><s:r><s:t>Strict</s:t></s:r></s:p>"                                   | 'http://purl.oclc.org/ooxml/wordprocessingml/main/'   || new WordBodyReading.Refused(WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE)
        "<s:p xmlns:s='NS'><s:r><s:t>Other</s:t></s:r></s:p>"                                    | 'http://schemas.openxmlformats.org/spreadsheetml/2006/main' || new WordBodyReading.Refused(WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE)
        "<w:p><mc:AlternateContent><mc:Choice Requires='s' xmlns:s='NS'>${run('Chosen')}</mc:Choice><mc:Fallback>${run('Fallback')}</mc:Fallback></mc:AlternateContent></w:p>" | 'http://purl.oclc.org/ooxml/wordprocessingml/main' || new WordBodyReading.Read('Before\n\nChosen')
        "<w:p><mc:AlternateContent><mc:Choice Requires='s' xmlns:s='NS'>${run('Chosen')}</mc:Choice><mc:Fallback>${run('Fallback')}</mc:Fallback></mc:AlternateContent></w:p>" | 'http://purl.oclc.org/ooxml/wordprocessingml/main/' || new WordBodyReading.Read('Before\n\nFallback')
    }

    def 'inserted rows stay, removed rows vanish and merged cells keep their exact separators'() {
        given:
        String removed = "<w:tr><w:trPr><w:del/></w:trPr><w:tc>${paragraph('X')}</w:tc><w:tc>${paragraph('Y')}</w:tc></w:tr>"
        String inserted = "<w:tr><w:trPr><w:ins/></w:trPr><w:tc>${paragraph('C')}</w:tc><w:tc><w:p/></w:tc><w:tc>${paragraph('D')}</w:tc></w:tr>"
        String spanning = "<w:tr><w:tc><w:tcPr><w:gridSpan w:val='2'/></w:tcPr>${paragraph('E')}</w:tc><w:tc>${paragraph('F')}</w:tc></w:tr>"
        String restart = "<w:tr><w:tc><w:tcPr><w:vMerge w:val='restart'/></w:tcPr>${paragraph('G')}</w:tc><w:tc>${paragraph('H')}</w:tc></w:tr>"
        String continued = "<w:tr><w:tc><w:tcPr><w:vMerge/></w:tcPr><w:p/></w:tc><w:tc>${paragraph('I')}</w:tc></w:tr>"
        String first = "<w:tr><w:tc>${paragraph('A')}</w:tc><w:tc>${paragraph('B')}</w:tc></w:tr>"

        when:
        def result = readWith("<w:tbl>${first}${removed}${inserted}${spanning}${restart}${continued}</w:tbl>")

        then:
        result == new WordBodyReading.Read('A\tB\nC\t\tD\nE\tF\nG\tH\n\tI')
    }

    def 'a cyclic style chain withholds the body and an exhausted chain reports the depth limit'() {
        given:
        String styles = chain.collect { id, base ->
            "<w:style w:type='character' w:styleId='${id}'>${base.isEmpty() ? '' : "<w:basedOn w:val='${base}'/>"}</w:style>"
        }.join()
        String content = paragraph('Before') + "<w:p><w:r><w:rPr><w:rStyle w:val='S0'/></w:rPr><w:t>After</w:t></w:r></w:p>"

        when:
        def result = readWith(content, styles, '', WordBodyLimits.builder().maximumDepth(4).build())

        then:
        result == expected

        where:
        chain                                                                        || expected
        [S0: 'S1', S1: 'S2', S2: '']                                                 || new WordBodyReading.Read('Before\n\nAfter')
        [S0: 'S1', S1: 'S0']                                                         || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
        [S0: 'S1', S1: 'S2', S2: 'S3', S3: 'S4', S4: 'S5', S5: '']                   || new WordBodyReading.StructureLimit(WordBodyStructureLimit.DEPTH)
    }

    def 'a conditional style on a cell whose column position is not provable withholds the body'() {
        given:
        String styles = "<w:style w:type='table' w:styleId='Grid'><w:tblStylePr w:type='lastCol'><w:rPr><w:vanish/></w:rPr></w:tblStylePr></w:style>"
        String properties = "<w:tblPr><w:tblStyle w:val='Grid'/><w:tblLook w:lastColumn='1'/></w:tblPr><w:tblGrid><w:gridCol/><w:gridCol/></w:tblGrid>"
        String content = paragraph('Before') + "<w:tbl>${properties}<w:tr>${cells}</w:tr></w:tbl>"

        when:
        def result = readWith(content, styles)

        then:
        result == expected

        where:
        cells                                                                       || expected
        "<w:tc>${paragraph('One')}</w:tc><w:tc>${paragraph('Two')}</w:tc>"          || new WordBodyReading.Read('Before\n\nOne\t')
        "<w:tc>${paragraph('One')}</w:tc>"                                          || new WordBodyReading.Refused(WordBodyRefusal.VISIBILITY_UNDETERMINED)
    }

    def 'unselected descendants are not charged against the node budget'() {
        given:
        String removed = '<w:p><w:del>' + run('x') * 50 + '</w:del></w:p>'
        def limits = WordBodyLimits.builder().maximumDepth(3).maximumNodes(nodes)

        when:
        def result = readWith(paragraph('A') + removed, '', '', limits.build())

        then:
        result == expected

        where:
        nodes || expected
        6     || new WordBodyReading.Read('A')
        5     || new WordBodyReading.StructureLimit(WordBodyStructureLimit.NODES)
    }
}
