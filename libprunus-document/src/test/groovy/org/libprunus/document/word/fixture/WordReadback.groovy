package org.libprunus.document.word.fixture

import java.util.regex.Matcher
import java.util.regex.Pattern
import org.apache.poi.xwpf.usermodel.Borders
import org.apache.poi.xwpf.usermodel.IBodyElement
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFHyperlinkRun
import org.apache.poi.xwpf.usermodel.XWPFNumbering
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.apache.poi.xwpf.usermodel.XWPFSDT
import org.apache.poi.xwpf.usermodel.XWPFStyles
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.apache.poi.xwpf.usermodel.XWPFTableCell
import org.apache.poi.xwpf.usermodel.XWPFTableRow
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTAbstractNum
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTLvl
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTNum
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTNumLvl

final class WordReadback {
    private static final Pattern FOOTNOTE_MARK = ~/\[footnoteRef:(-?\d+)\]/

    final List<Paragraph> body = []
    final List<List<List<Paragraph>>> tables = []
    final List<String> tableStyleNames = []
    final List<List<Boolean>> tableRepeatHeaders = []
    final List<String> bodyOutline = []
    final List<String> contentControlTexts = []
    final List<List<String>> headerOutlines = []
    final byte[] bytes
    final List<List<Paragraph>> headerParagraphs = []
    final List<List<Paragraph>> footerParagraphs = []
    final List<List<List<String>>> nestedTables = []
    final List<String> footnotes = []
    final List<String> styleNames = []

    static WordReadback of(byte[] docx) {
        new XWPFDocument(new ByteArrayInputStream(docx)).withCloseable { new WordReadback(it, docx) }
    }

    private WordReadback(XWPFDocument document, byte[] bytes) {
        this.bytes = bytes
        XWPFStyles styles = document.styles
        styles?.styles?.each { styleNames << it.name }
        document.bodyElements.each { IBodyElement element ->
            if (element instanceof XWPFParagraph) {
                body << summarize(element, document)
                bodyOutline << "P:${body.last().text}".toString()
            } else if (element instanceof XWPFSDT) {
                contentControlTexts << element.content.text.trim()
                bodyOutline << "S:${element.content.text.trim()}".toString()
            } else if (element instanceof XWPFTable) {
                tables << element.rows.collect { XWPFTableRow row ->
                    row.tableCells.collect { XWPFTableCell cell ->
                        cell.paragraphs.collect { summarize(it, document) }
                    }
                }
                tableStyleNames << styleName(styles, element.styleID)
                tableRepeatHeaders << element.rows.collect { XWPFTableRow row -> row.repeatHeader }
                bodyOutline << 'T'
            }
        }
        document.headerList.each {
            headerParagraphs << it.paragraphs.collect { summarize(it, document) }
            headerOutlines << it.bodyElements.collect { IBodyElement element ->
                element instanceof XWPFParagraph ? "P:${summarize(element, document).text}".toString() : 'T'
            }
        }
        document.footerList.each { footerParagraphs << it.paragraphs.collect { summarize(it, document) } }
        document.tables.each { XWPFTable table ->
            table.rows.each { XWPFTableRow row ->
                row.tableCells.each { XWPFTableCell cell ->
                    cell.tables.each { XWPFTable nested ->
                        nestedTables << nested.rows.collect { XWPFTableRow nestedRow ->
                            nestedRow.tableCells.collect { XWPFTableCell nestedCell -> nestedCell.paragraphs*.text.join('\n') }
                        }
                    }
                }
            }
        }
        body*.footnoteIds.flatten().each { Integer id ->
            footnotes << document.getFootnoteByID(id).paragraphs.collect { summarize(it, document).text }.join('\n').trim()
        }
    }

    @Override
    String toString() {
        "WordReadback${bodyOutline}"
    }

    List<List<String>> getHeaders() {
        headerParagraphs.collect { it*.text }
    }

    List<List<String>> getFooters() {
        footerParagraphs.collect { it*.text }
    }

    List<String> bodyTexts() {
        body*.text
    }

    List<String> bodyStyleNames() {
        body*.styleName
    }

    List<String> bodyStyleIds() {
        body*.styleId
    }

    int styleCount(String name) {
        styleNames.count { it == name } as int
    }

    List<List<List<String>>> tableTexts() {
        tables.collect { table ->
            table.collect { row -> row.collect { cell -> cell*.text.join('\n') } }
        }
    }

    List<List<String>> filledCells(int tableIndex) {
        tableTexts()[tableIndex].collect { row -> row.findAll { !it.isEmpty() } }
    }

    List<String> propertyValuesOver(int paragraphIndex, String needle, String property) {
        body[paragraphIndex].propertyValuesOver(needle, property)
    }

    private static Paragraph summarize(XWPFParagraph paragraph, XWPFDocument document) {
        XWPFStyles styles = document.styles
        List<Integer> footnoteIds = []
        List<Run> runs = paragraph.runs.collect { XWPFRun run ->
            String raw = run.text()
            Matcher marks = FOOTNOTE_MARK.matcher(raw)
            while (marks.find()) footnoteIds << Integer.parseInt(marks.group(1))
            new Run(
                text: raw.replaceAll(FOOTNOTE_MARK, ''),
                bold: run.bold,
                italic: run.italic,
                strike: run.strikeThrough,
                font: run.fontFamily,
                characterStyleName: styleName(styles, run.style))
        }
        List<Map<String, String>> links = []
        String previousId = null
        paragraph.runs.each { XWPFRun run ->
            if (!(run instanceof XWPFHyperlinkRun)) {
                previousId = null
                return
            }
            if (run.hyperlinkId != null && run.hyperlinkId == previousId) {
                links.last().text += run.text()
            } else {
                links << [text: run.text(), url: run.getHyperlink(document)?.URL]
            }
            previousId = run.hyperlinkId
        }
        List<String> hyperlinks = links.collect { "${it.text} -> ${it.url}".toString() }
        new Paragraph(
            text: runs*.text.join(''),
            styleId: paragraph.styleID,
            styleName: styleName(styles, paragraph.styleID),
            runs: runs,
            breaks: runs*.text.join('').count('\n'),
            footnoteIds: footnoteIds,
            footnoteReferences: footnoteIds.size(),
            hyperlinks: hyperlinks,
            numbering: numbering(document, paragraph),
            bottomBorder: paragraph.borderBottom != Borders.NONE,
            indentLeft: paragraph.indentationLeft,
            alignment: paragraph.alignment?.toString(),
            inlineControlTexts: paragraph.IRuns.findAll { it instanceof XWPFSDT }.collect { it.content.text })
    }

    private static String styleName(XWPFStyles styles, String id) {
        if (id == null || styles == null) return null
        styles.getStyle(id)?.name
    }

    private static Numbering numbering(XWPFDocument document, XWPFParagraph paragraph) {
        BigInteger numberId = paragraph.numID
        if (numberId == null) return null
        int level = paragraph.numIlvl == null ? 0 : paragraph.numIlvl.intValue()
        XWPFNumbering numbering = document.numbering
        CTNum number = numbering.getNum(numberId).getCTNum()
        CTAbstractNum abstractNumber = numbering.getAbstractNum(number.getAbstractNumId().getVal()).getCTAbstractNum()
        CTLvl abstractLevel = abstractNumber.getLvlList().find { it.getIlvl().intValue() == level }
        CTNumLvl override = number.getLvlOverrideList().find { it.getIlvl().intValue() == level }
        Integer start = override?.isSetStartOverride() ? override.getStartOverride().getVal().intValue()
                : (abstractLevel?.isSetStart() ? abstractLevel.getStart().getVal().intValue() : null)
        Integer indent = abstractLevel?.isSetPPr() && abstractLevel.getPPr().isSetInd() && abstractLevel.getPPr().getInd().isSetLeft()
                ? Integer.parseInt(abstractLevel.getPPr().getInd().getLeft().toString()) : null
        new Numbering(
            numberId: numberId.intValue(),
            level: level,
            format: abstractLevel?.isSetNumFmt() ? abstractLevel.getNumFmt().getVal().toString() : null,
            start: start == null ? 1 : start,
            levelIndent: indent)
    }

    static final class Run {
        String text
        boolean bold
        boolean italic
        boolean strike
        String font
        String characterStyleName

        String getFormatting() {
            List<String> parts = []
            if (bold) parts << 'bold'
            if (italic) parts << 'italic'
            if (strike) parts << 'strike'
            parts.isEmpty() ? 'plain' : parts.join('+')
        }
    }

    static final class Numbering {
        int numberId
        int level
        String format
        int start
        Integer levelIndent
    }

    static final class Paragraph {
        String text
        String styleId
        String styleName
        List<Run> runs
        int breaks
        List<Integer> footnoteIds
        int footnoteReferences
        List<String> hyperlinks
        Numbering numbering
        boolean bottomBorder
        int indentLeft
        String alignment
        List<String> inlineControlTexts

        List<String> propertyValuesOver(String needle, String property) {
            int start = text.indexOf(needle)
            if (start < 0) throw new AssertionError("'${needle}' is not in paragraph '${text}'")
            Set<String> values = new TreeSet<>()
            int offset = 0
            runs.each { Run run ->
                int end = offset + run.text.length()
                if (end > start && offset < start + needle.length()) values << (run."$property" ?: '-').toString()
                offset = end
            }
            values.toList()
        }
    }
}
