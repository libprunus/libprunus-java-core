package org.libprunus.document.word.template.fixture

import org.libprunus.document.word.fixture.SentinelXml
import org.libprunus.document.word.fixture.WordTemplateBuilder

enum MarkerCompanion {
    PICTURE('<w:r><w:pict/></w:r>', false),
    DRAWING('<w:r><w:drawing/></w:r>', false),
    TAB('<w:r><w:tab/></w:r>', false),
    LINE_BREAK('<w:r><w:br/></w:r>', false),
    FIELD('<w:fldSimple w:instr="PAGE"><w:r><w:t>1</w:t></w:r></w:fldSimple>', false),
    HYPERLINK('<w:hyperlink w:anchor="section"><w:r><w:t> </w:t></w:r></w:hyperlink>', false),
    INLINE_CONTROL('<w:sdt><w:sdtContent><w:r><w:t> </w:t></w:r></w:sdtContent></w:sdt>', false),
    BOOKMARK('<w:bookmarkStart w:id="7" w:name="section"/><w:bookmarkEnd w:id="7"/>', true),
    PROOFING_MARK('<w:proofErr w:type="spellStart"/>', true),
    RENDERED_PAGE_BREAK('<w:r><w:lastRenderedPageBreak/></w:r>', true),
    BLANK_TEXT('<w:r><w:t xml:space="preserve">   </w:t></w:r>', true)

    final String xml
    final boolean holdsOnlyMarker

    MarkerCompanion(String xml, boolean holdsOnlyMarker) {
        this.xml = xml
        this.holdsOnlyMarker = holdsOnlyMarker
    }

    static List<MarkerCompanion> beside() {
        values().findAll { !it.holdsOnlyMarker }
    }

    static List<MarkerCompanion> harmless() {
        values().findAll { it.holdsOnlyMarker }
    }

    String xmlElement() {
        switch (this) {
            case PICTURE -> '<w:pict'
            case DRAWING -> '<w:drawing'
            case TAB -> '<w:tab'
            case LINE_BREAK -> '<w:br'
            case FIELD -> '<w:fldSimple'
            case HYPERLINK -> '<w:hyperlink'
            case INLINE_CONTROL -> '<w:sdt'
            case BOOKMARK, PROOFING_MARK, RENDERED_PAGE_BREAK, BLANK_TEXT -> throw new IllegalStateException(name())
        }
    }

    byte[] besidePartStart() {
        SentinelXml.replaceRun(WordTemplateBuilder.template()
                .paragraph('Intro')
                .paragraph('{{#group}}', SentinelXml.SENTINEL)
                .paragraph('{{name}}')
                .paragraph('{{/group}}')
                .build(), xml)
    }

    byte[] besidePlaceholder() {
        SentinelXml.replaceRun(WordTemplateBuilder.template()
                .paragraph('Intro')
                .paragraph('{{note}}', SentinelXml.SENTINEL)
                .build(), xml)
    }
}
