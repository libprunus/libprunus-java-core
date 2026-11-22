package org.libprunus.document.word.fixture

import org.apache.poi.openxml4j.opc.PackagePart
import org.apache.poi.openxml4j.opc.PackagePartName
import org.apache.poi.openxml4j.opc.PackagingURIHelper
import org.apache.poi.openxml4j.opc.TargetMode
import org.apache.poi.wp.usermodel.HeaderFooterType
import org.apache.poi.xwpf.model.XWPFHeaderFooterPolicy
import org.apache.poi.xwpf.usermodel.XWPFComment
import org.apache.poi.xwpf.usermodel.XWPFComments
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFEndnote
import org.apache.poi.xwpf.usermodel.XWPFFooter
import org.apache.poi.xwpf.usermodel.XWPFFootnote
import org.apache.poi.xwpf.usermodel.XWPFFootnotes
import org.apache.poi.xwpf.usermodel.XWPFHeader
import org.apache.poi.xwpf.usermodel.XWPFHyperlinkRun
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.apache.poi.xwpf.usermodel.XWPFStyle
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.apache.poi.xwpf.usermodel.XWPFTableCell
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFtnEdn
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTHdrFtrRef
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTHyperlink
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSdtBlock
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSdtContentBlock
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTbl
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STFtnEdn
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STHdrFtr
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STStyleType

final class WordTemplateBuilder {
    private final XWPFDocument document = new XWPFDocument()
    private static final String EMBEDDED_PACKAGE_CONTENT_TYPE = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
    private static final String EMBEDDED_PACKAGE_RELATIONSHIP = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships/package'

    private final List<CTSectPr> sectionProperties = []
    private XWPFTable lastTable

    private WordTemplateBuilder() {}

    static WordTemplateBuilder template() {
        new WordTemplateBuilder()
    }

    static byte[] documentOf(List<String> paragraphs) {
        WordTemplateBuilder builder = template()
        paragraphs.each { builder.paragraph(it) }
        builder.build()
    }

    WordTemplateBuilder paragraphStyle(String id, String name) {
        style(STStyleType.PARAGRAPH, id, name)
    }

    WordTemplateBuilder characterStyle(String id, String name) {
        style(STStyleType.CHARACTER, id, name)
    }

    WordTemplateBuilder tableStyle(String id, String name) {
        style(STStyleType.TABLE, id, name)
    }

    WordTemplateBuilder withBuiltInStyles() {
        paragraphStyle('Quote', 'Quote')
                .characterStyle('HTMLCode', 'HTML Code')
                .paragraphStyle('HTMLPreformatted', 'HTML Preformatted')
                .paragraphStyle('ListParagraph', 'List Paragraph')
                .tableStyle('TableGrid', 'Table Grid')
    }

    WordTemplateBuilder paragraph(Object... runs) {
        fill(document.createParagraph(), runs)
        this
    }

    WordTemplateBuilder styledParagraph(String styleId, Object... runs) {
        XWPFParagraph paragraph = document.createParagraph()
        paragraph.setStyle(styleId)
        fill(paragraph, runs)
        this
    }

    WordTemplateBuilder table(List<List<Object>> rows) {
        int columns = rows*.size().max()
        XWPFTable table = document.createTable(rows.size(), columns)
        lastTable = table
        rows.eachWithIndex { List<Object> cells, int rowIndex ->
            cells.eachWithIndex { Object content, int columnIndex ->
                XWPFTableCell cell = table.getRow(rowIndex).getCell(columnIndex)
                List<String> texts = content instanceof List ? content : [content]
                texts.eachWithIndex { String text, int index ->
                    fill(index == 0 ? cell.paragraphs[0] : cell.addParagraph(), [text] as Object[])
                }
            }
        }
        this
    }

    WordTemplateBuilder contentControl(String text) {
        document.document.body.addNewSdt().addNewSdtContent().addNewP().addNewR().addNewT().setStringValue(text)
        this
    }

    WordTemplateBuilder inlineContentControl(String before, String controlText, String after) {
        XWPFParagraph paragraph = document.createParagraph()
        fill(paragraph, [before] as Object[])
        paragraph.CTP.addNewSdt().addNewSdtContent().addNewR().addNewT().setStringValue(controlText)
        fill(paragraph, [after] as Object[])
        this
    }

    WordTemplateBuilder hyperlinkParagraph(String before, Object linkRuns, String after) {
        XWPFParagraph paragraph = document.createParagraph()
        fill(paragraph, [before] as Object[])
        List<String> texts = linkRuns instanceof List ? linkRuns : [linkRuns as String]
        XWPFHyperlinkRun first = paragraph.createHyperlinkRun('https://example.com/p')
        first.setText(texts[0])
        texts.drop(1).each { String text -> new XWPFRun(first.CTHyperlink.addNewR(), paragraph).setText(text) }
        fill(paragraph, [after] as Object[])
        this
    }

    WordTemplateBuilder anchorHyperlinkParagraph(String before, Object linkRuns, String after) {
        XWPFParagraph paragraph = document.createParagraph()
        fill(paragraph, [before] as Object[])
        CTHyperlink link = paragraph.CTP.addNewHyperlink()
        link.setAnchor('section')
        List<String> texts = linkRuns instanceof List ? linkRuns : [linkRuns as String]
        texts.each { String text -> new XWPFRun(link.addNewR(), paragraph).setText(text) }
        fill(paragraph, [after] as Object[])
        this
    }

    WordTemplateBuilder controlInCell(int row, int column, String text) {
        lastTable.getRow(row).getCell(column).paragraphs[0].CTP.addNewSdt().addNewSdtContent().addNewR().addNewT().setStringValue(text)
        this
    }

    WordTemplateBuilder contentControlWithTable(List<List<String>> rows) {
        CTSdtContentBlock content = document.document.body.addNewSdt().addNewSdtContent()
        addTable(content.addNewTbl(), rows)
        content.addNewP()
        this
    }

    WordTemplateBuilder nestedContentControl(String text) {
        CTSdtContentBlock outer = document.document.body.addNewSdt().addNewSdtContent()
        CTSdtBlock inner = outer.addNewSdt()
        inner.addNewSdtContent().addNewP().addNewR().addNewT().setStringValue(text)
        this
    }

    WordTemplateBuilder nestedTable(List<List<String>> rows) {
        XWPFTableCell cell = lastTable.getRow(0).getCell(0)
        addTable(cell.CTTc.addNewTbl(), rows)
        cell.CTTc.addNewP()
        this
    }

    WordTemplateBuilder header(Object... runs) {
        XWPFHeader header = document.createHeader(HeaderFooterType.DEFAULT)
        fill(header.paragraphs.isEmpty() ? header.createParagraph() : header.paragraphs[0], runs)
        this
    }

    WordTemplateBuilder footer(Object... runs) {
        XWPFFooter footer = document.createFooter(HeaderFooterType.DEFAULT)
        fill(footer.paragraphs.isEmpty() ? footer.createParagraph() : footer.paragraphs[0], runs)
        this
    }

    WordTemplateBuilder sectionBreak() {
        XWPFParagraph paragraph = document.createParagraph()
        fill(paragraph, ['Section end'] as Object[])
        sectionProperties << paragraph.CTP.addNewPPr().addNewSectPr()
        this
    }

    WordTemplateBuilder header(int section, PageKind kind, Object... runs) {
        XWPFHeader header = policyOf(section).createHeader(kind.reference)
        fill(header.paragraphs.isEmpty() ? header.createParagraph() : header.paragraphs[0], runs)
        this
    }

    WordTemplateBuilder footer(int section, PageKind kind, Object... runs) {
        XWPFFooter footer = policyOf(section).createFooter(kind.reference)
        fill(footer.paragraphs.isEmpty() ? footer.createParagraph() : footer.paragraphs[0], runs)
        this
    }

    WordTemplateBuilder unreferencedHeader(Object... runs) {
        header(1, PageKind.DEFAULT, runs)
        sectionPropertiesOf(1).removeHeaderReference(0)
        this
    }

    WordTemplateBuilder noteSeparators() {
        [document.createFootnotes(), document.createEndnotes()].each { notes ->
            ['separator', 'continuationSeparator'].eachWithIndex { String kind, int index ->
                CTFtnEdn separator = CTFtnEdn.Factory.newInstance()
                separator.setType(STFtnEdn.Enum.forString(kind))
                separator.setId(BigInteger.valueOf(index - 1L))
                separator.addNewP().addNewR().addNewSeparator()
                notes instanceof XWPFFootnotes ? notes.addFootnote(separator) : notes.addEndnote(separator)
            }
        }
        this
    }

    WordTemplateBuilder footnote(String... paragraphTexts) {
        XWPFFootnote note = document.createFootnote()
        paragraphTexts.each { String text -> fill(note.createParagraph(), [text] as Object[]) }
        this
    }

    WordTemplateBuilder untypedFootnote(String... paragraphTexts) {
        XWPFFootnote note = document.createFootnote()
        note.CTFtnEdn.unsetType()
        paragraphTexts.each { String text -> fill(note.createParagraph(), [text] as Object[]) }
        this
    }

    WordTemplateBuilder endnote(String... paragraphTexts) {
        XWPFEndnote note = document.createEndnote()
        paragraphTexts.each { String text -> fill(note.createParagraph(), [text] as Object[]) }
        this
    }

    WordTemplateBuilder comment(String... paragraphTexts) {
        XWPFComments comments = document.createComments()
        XWPFComment comment = comments.createComment(BigInteger.valueOf(comments.comments.size()))
        paragraphTexts.each { String text -> fill(comment.createParagraph(), [text] as Object[]) }
        this
    }

    WordTemplateBuilder sharedDefaultHeader(int owner, int other) {
        XWPFHeader header = policyOf(owner).getDefaultHeader()
        CTHdrFtrRef reference = sectionPropertiesOf(other).addNewHeaderReference()
        reference.setType(STHdrFtr.DEFAULT)
        reference.setId(document.getRelationId(header))
        this
    }

    WordTemplateBuilder embeddedPackage(String entryName, byte[] content) {
        PackagePartName name = PackagingURIHelper.createPartName('/word/embeddings/' + entryName)
        PackagePart part = document.package.createPart(name, EMBEDDED_PACKAGE_CONTENT_TYPE)
        part.outputStream.withCloseable { it.write(content) }
        document.packagePart.addRelationship(name, TargetMode.INTERNAL, EMBEDDED_PACKAGE_RELATIONSHIP)
        this
    }

    byte[] build() {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        document.withCloseable { it.write(output) }
        output.toByteArray()
    }

    private XWPFHeaderFooterPolicy policyOf(int section) {
        new XWPFHeaderFooterPolicy(document, sectionPropertiesOf(section))
    }

    private CTSectPr sectionPropertiesOf(int section) {
        if (section <= sectionProperties.size()) return sectionProperties[section - 1]
        document.document.body.isSetSectPr() ? document.document.body.sectPr : document.document.body.addNewSectPr()
    }

    private WordTemplateBuilder style(STStyleType.Enum type, String id, String name) {
        CTStyle definition = CTStyle.Factory.newInstance()
        definition.setStyleId(id)
        definition.addNewName().setVal(name)
        definition.setType(type)
        document.createStyles().addStyle(new XWPFStyle(definition))
        this
    }

    private static void fill(XWPFParagraph paragraph, Object[] runs) {
        runs.each { Object spec ->
            Map<String, Object> attributes = spec instanceof Map ? spec : [text: spec]
            String text = attributes.text
            if (text.isEmpty()) return
            XWPFRun run = paragraph.createRun()
            run.setText(text)
            if (attributes.bold) run.setBold(true)
            if (attributes.italic) run.setItalic(true)
            if (attributes.font) run.setFontFamily(attributes.font as String)
        }
    }

    private static void addTable(CTTbl table, List<List<String>> rows) {
        rows.each { List<String> texts ->
            def row = table.addNewTr()
            texts.each { String text -> row.addNewTc().addNewP().addNewR().addNewT().setStringValue(text) }
        }
    }
}
