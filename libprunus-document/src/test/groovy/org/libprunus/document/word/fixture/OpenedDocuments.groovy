package org.libprunus.document.word.fixture

import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.apache.xmlbeans.XmlCursor
import org.apache.xmlbeans.XmlObject
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR

final class OpenedDocuments {
    static final String WORD_NAMESPACE = 'http://schemas.openxmlformats.org/wordprocessingml/2006/main'

    private OpenedDocuments() {}

    static XWPFDocument open(byte[] bytes) {
        new XWPFDocument(new ByteArrayInputStream(bytes))
    }

    static XWPFParagraph paragraphWith(XWPFDocument document, String text) {
        document.bodyElements.findAll { it instanceof XWPFParagraph }.find { it.text == text } as XWPFParagraph
    }

    static XWPFParagraph paragraphOfRuns(XWPFDocument document, List<String> runChildren) {
        XWPFParagraph paragraph = document.createParagraph()
        runChildren.each { String children ->
            XWPFRun run = paragraph.createRun()
            run.getCTR().set(CTR.Factory.parse("<xml-fragment xmlns:w=\"${WORD_NAMESPACE}\">${children}</xml-fragment>".toString()))
        }
        paragraph
    }

    static String preservation(XWPFRun run, int childIndex) {
        run.getCTR().domNode.childNodes.item(childIndex).getAttributeNS('http://www.w3.org/XML/1998/namespace', 'space')
    }

    static byte[] withContentTypeElement(byte[] archive, String element) {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        new ZipInputStream(new ByteArrayInputStream(archive)).withCloseable { input ->
            new ZipOutputStream(output).withCloseable { zip ->
                ZipEntry entry
                while ((entry = input.nextEntry) != null) {
                    String content = new String(input.readAllBytes(), 'UTF-8')
                    zip.putNextEntry(new ZipEntry(entry.name))
                    zip.write((entry.name == '[Content_Types].xml' ? content.replace('</Types>', element + '</Types>') : content).getBytes('UTF-8'))
                    zip.closeEntry()
                }
            }
        }
        output.toByteArray()
    }

    static byte[] write(XWPFDocument document) {
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        document.write(out)
        out.toByteArray()
    }

    static void insertContentControlBefore(XWPFParagraph anchor) {
        insertBefore(anchor, '<w:sdt><w:sdtContent><w:p/></w:sdtContent></w:sdt>')
    }

    static void insertBefore(XWPFParagraph anchor, String element) {
        XmlObject fragment = XmlObject.Factory.parse("<w:wrapper xmlns:w=\"${WORD_NAMESPACE}\">${element}</w:wrapper>".toString())
        XmlCursor source = fragment.newCursor()
        XmlCursor target = anchor.getCTP().newCursor()
        try {
            source.toFirstChild()
            source.toFirstChild()
            source.copyXml(target)
        } finally {
            source.close()
            target.close()
        }
    }

    static void appendToParagraph(XWPFParagraph paragraph, String element) {
        XmlObject fragment = XmlObject.Factory.parse("<w:wrapper xmlns:w=\"${WORD_NAMESPACE}\">${element}</w:wrapper>".toString())
        XmlCursor source = fragment.newCursor()
        XmlCursor target = paragraph.getCTP().newCursor()
        try {
            source.toFirstChild()
            target.toEndToken()
            boolean more = source.toFirstChild()
            while (more) {
                source.copyXml(target)
                more = source.toNextSibling()
            }
        } finally {
            source.close()
            target.close()
        }
    }

    static List<String> childrenOf(XWPFRun run) {
        List<String> names = []
        def nodes = run.getCTR().domNode.childNodes
        for (int index = 0; index < nodes.length; index++) {
            def node = nodes.item(index)
            names << (node.localName == 't' ? "t:${node.firstChild?.nodeValue ?: ''}".toString() : node.localName)
        }
        names
    }
}
