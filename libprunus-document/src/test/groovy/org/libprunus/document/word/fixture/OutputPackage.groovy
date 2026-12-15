package org.libprunus.document.word.fixture

import java.time.LocalDateTime
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.w3c.dom.Element

final class OutputPackage {
    private static final String WORD_NAMESPACE = 'http://schemas.openxmlformats.org/wordprocessingml/2006/main'
    private static final String OFFICE_RELATIONSHIPS_NAMESPACE = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
    private static final String RELATIONSHIPS_NAMESPACE = 'http://schemas.openxmlformats.org/package/2006/relationships'

    private OutputPackage() {}

    static List<String> entryNames(byte[] docx) {
        List<String> names = []
        new ZipInputStream(new ByteArrayInputStream(docx)).withCloseable { ZipInputStream input ->
            def entry
            while ((entry = input.nextEntry) != null) names << entry.name
        }
        names
    }

    static byte[] entryBytes(byte[] docx, String entryName) {
        new ZipInputStream(new ByteArrayInputStream(docx)).withCloseable { ZipInputStream input ->
            def entry
            while ((entry = input.nextEntry) != null) {
                if (entry.name == entryName) return input.readAllBytes()
            }
            null
        }
    }

    static List<LocalDateTime> entryTimes(byte[] docx) {
        List<LocalDateTime> times = []
        new ZipInputStream(new ByteArrayInputStream(docx)).withCloseable { ZipInputStream input ->
            def entry
            while ((entry = input.nextEntry) != null) times << entry.timeLocal
        }
        times
    }

    static String coreXml(byte[] docx) {
        byte[] bytes = entryBytes(docx, 'docProps/core.xml')
        bytes == null ? '' : new String(bytes, 'UTF-8')
    }

    static String allText(byte[] docx) {
        StringBuilder text = new StringBuilder()
        new ZipInputStream(new ByteArrayInputStream(docx)).withCloseable { ZipInputStream input ->
            def entry
            while ((entry = input.nextEntry) != null) {
                if (entry.name.endsWith('.xml') || entry.name.endsWith('.rels')) text.append(new String(input.readAllBytes(), 'UTF-8')).append('\n')
            }
        }
        text.toString()
    }

    static String documentXml(byte[] docx) {
        new ZipInputStream(new ByteArrayInputStream(docx)).withCloseable { ZipInputStream input ->
            def entry
            while ((entry = input.nextEntry) != null) {
                if (entry.name == 'word/document.xml') return new String(input.readAllBytes(), 'UTF-8')
            }
            null
        }
    }

    static List<Map<String, Object>> hyperlinks(byte[] docx, String partName = 'word/document.xml') {
        byte[] part = requiredPart(docx, partName)
        String relationshipsName = partName.replaceFirst(~'([^/]+)$', '_rels/$1.rels')
        Map<String, Map<String, String>> relationshipsById = relationships(docx)
                .findAll { it.source == relationshipsName }
                .collectEntries { [(it.id): it] }
        def links = parse(part).getElementsByTagNameNS(WORD_NAMESPACE, 'hyperlink')
        List<Map<String, Object>> found = []
        for (int index = 0; index < links.length; index++) {
            Element link = (Element) links.item(index)
            List<String> texts = []
            List<String> italicTexts = []
            def runs = link.getElementsByTagNameNS(WORD_NAMESPACE, 'r')
            for (int runIndex = 0; runIndex < runs.length; runIndex++) {
                Element run = (Element) runs.item(runIndex)
                String text = run.getTextContent()
                texts << text
                if (run.getElementsByTagNameNS(WORD_NAMESPACE, 'i').length > 0) italicTexts << text
            }
            String id = link.getAttributeNS(OFFICE_RELATIONSHIPS_NAMESPACE, 'id')
            Map<String, String> relationship = relationshipsById[id]
            found << [
                id: id,
                anchor: link.getAttributeNS(WORD_NAMESPACE, 'anchor'),
                tooltip: link.hasAttributeNS(WORD_NAMESPACE, 'tooltip') ? link.getAttributeNS(WORD_NAMESPACE, 'tooltip') : null,
                target: relationship?.target,
                targetMode: relationship?.mode,
                relationshipType: relationship?.type,
                text: texts.join(''),
                italicText: italicTexts.join('')
            ]
        }
        found
    }

    static List<String> footnoteReferenceIds(byte[] docx) {
        byte[] part = requiredPart(docx, 'word/document.xml')
        def references = parse(part).getElementsByTagNameNS(WORD_NAMESPACE, 'footnoteReference')
        (0..<references.length).collect { ((Element) references.item(it)).getAttributeNS(WORD_NAMESPACE, 'id') }
    }

    static List<String> normalFootnoteIds(byte[] docx) {
        def notes = parse(requiredPart(docx, 'word/footnotes.xml')).getElementsByTagNameNS(WORD_NAMESPACE, 'footnote')
        (0..<notes.length).collect { (Element) notes.item(it) }
                .findAll { it.getAttributeNS(WORD_NAMESPACE, 'type') in ['', 'normal'] }
                .collect { it.getAttributeNS(WORD_NAMESPACE, 'id') }
    }

    static Map<String, String> footnoteTexts(byte[] docx) {
        textsOfFootnotes(requiredPart(docx, 'word/footnotes.xml'))
    }

    static Map<String, String> footnoteTextsIfPartPresent(byte[] docx) {
        byte[] part = entryBytes(docx, 'word/footnotes.xml')
        part == null ? [:] : textsOfFootnotes(part)
    }

    private static Map<String, String> textsOfFootnotes(byte[] part) {
        def notes = parse(part).getElementsByTagNameNS(WORD_NAMESPACE, 'footnote')
        Map<String, String> texts = [:]
        for (int index = 0; index < notes.length; index++) {
            Element note = (Element) notes.item(index)
            String type = note.getAttributeNS(WORD_NAMESPACE, 'type')
            if (!type.isEmpty() && type != 'normal') continue
            def paragraphs = note.getElementsByTagNameNS(WORD_NAMESPACE, 'p')
            List<String> lines = (0..<paragraphs.length).collect { ((Element) paragraphs.item(it)).getTextContent() }
            texts[note.getAttributeNS(WORD_NAMESPACE, 'id')] = lines.join('\n').trim()
        }
        texts
    }

    static List<String> referencedFootnotes(byte[] docx) {
        List<String> ids = footnoteReferenceIds(docx)
        if (ids.isEmpty()) return []
        Map<String, String> texts = footnoteTexts(docx)
        ids.collect { texts[it] }
    }

    static List<List<String>> referencedFootnoteOutlines(byte[] docx) {
        List<String> ids = footnoteReferenceIds(docx)
        if (ids.isEmpty()) return []
        byte[] part = requiredPart(docx, 'word/footnotes.xml')
        Map<String, List<String>> outlines = [:]
        def notes = parse(part).getElementsByTagNameNS(WORD_NAMESPACE, 'footnote')
        for (int index = 0; index < notes.length; index++) {
            Element note = (Element) notes.item(index)
            String type = note.getAttributeNS(WORD_NAMESPACE, 'type')
            if (!type.isEmpty() && type != 'normal') continue
            List<String> outline = []
            for (def child = note.firstChild; child != null; child = child.nextSibling) {
                if (!(child instanceof Element)) continue
                Element block = (Element) child
                if (block.localName == 'p') outline << outlineOfParagraph(block)
                if (block.localName == 'tbl') outline << 'T:' + block.getElementsByTagNameNS(WORD_NAMESPACE, 'tc').with { cells ->
                    (0..<cells.length).collect { ((Element) cells.item(it)).getTextContent().trim() }.join('|')
                }
            }
            outlines[note.getAttributeNS(WORD_NAMESPACE, 'id')] = outline
        }
        ids.collect { outlines[it] }
    }

    private static String outlineOfParagraph(Element paragraph) {
        String kind = 'P'
        def bookmarks = paragraph.getElementsByTagNameNS(WORD_NAMESPACE, 'bookmarkStart')
        if ((0..<bookmarks.length).any { ((Element) bookmarks.item(it)).getAttributeNS(WORD_NAMESPACE, 'name').startsWith('_PrunusCode') }) {
            kind = 'C'
        }
        def indents = paragraph.getElementsByTagNameNS(WORD_NAMESPACE, 'ind')
        if (indents.length > 0) {
            String left = ((Element) indents.item(0)).getAttributeNS(WORD_NAMESPACE, 'left')
            if (!left.isEmpty() && Integer.parseInt(left) > 0) kind = 'Q'
        }
        if (paragraph.getElementsByTagNameNS(WORD_NAMESPACE, 'numPr').length > 0) kind = 'L'
        kind + ':' + paragraph.getTextContent().trim()
    }

    private static byte[] requiredPart(byte[] docx, String partName) {
        byte[] part = entryBytes(docx, partName)
        if (part == null) throw new AssertionError("The package has no part ${partName}")
        part
    }

    private static org.w3c.dom.Document parse(byte[] xml) {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance()
        factory.setNamespaceAware(true)
        factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml))
    }

    static List<Map<String, String>> relationships(byte[] docx) {
        List<Map<String, String>> found = []
        new ZipInputStream(new ByteArrayInputStream(docx)).withCloseable { ZipInputStream input ->
            def entry
            while ((entry = input.nextEntry) != null) {
                if (!entry.name.endsWith('.rels')) continue
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance()
                factory.setNamespaceAware(true)
                def xml = factory.newDocumentBuilder().parse(new ByteArrayInputStream(input.readAllBytes()))
                def nodes = xml.getElementsByTagNameNS(RELATIONSHIPS_NAMESPACE, 'Relationship')
                for (int index = 0; index < nodes.length; index++) {
                    Element element = (Element) nodes.item(index)
                    found << [
                        source: entry.name,
                        id: element.getAttribute('Id'),
                        type: element.getAttribute('Type'),
                        target: element.getAttribute('Target'),
                        mode: element.getAttribute('TargetMode')
                    ]
                }
            }
        }
        found
    }

    static List<String> unresolvedTargets(byte[] docx) {
        Set<String> names = entryNames(docx).toSet()
        relationships(docx).findAll { it.mode != 'External' }.findAll { relationship ->
            String directory = relationship.source.contains('_rels/') ? relationship.source.substring(0, relationship.source.indexOf('_rels/')) : ''
            String resolved = relationship.target.startsWith('/') ? relationship.target.substring(1) :
                    new URI(directory + relationship.target).normalize().path
            !names.contains(resolved)
        }.collect { it.source + ' -> ' + it.target }
    }

    static List<Map<String, String>> relationshipsOfType(byte[] docx, String type) {
        relationships(docx).findAll { it.type == type }
    }

    static Map<String, Object> metadata(byte[] docx) {
        new XWPFDocument(new ByteArrayInputStream(docx)).withCloseable { XWPFDocument document ->
            def core = document.properties.coreProperties
            def extended = document.properties.extendedProperties.underlyingProperties
            [
                creator: core.creator ?: '',
                lastModifiedBy: core.lastModifiedByUser ?: '',
                title: core.title ?: '',
                subject: core.subject ?: '',
                keywords: core.keywords ?: '',
                description: core.description ?: '',
                category: core.category ?: '',
                revision: core.revision ?: '',
                created: core.created,
                modified: core.modified,
                language: core.underlyingProperties.languageProperty.orElse(''),
                contentStatus: core.underlyingProperties.contentStatusProperty.orElse(''),
                contentType: core.underlyingProperties.contentTypeProperty.orElse(''),
                identifier: core.underlyingProperties.identifierProperty.orElse(''),
                version: core.underlyingProperties.versionProperty.orElse(''),
                lastPrinted: core.underlyingProperties.lastPrintedProperty.orElse(null),
                application: extended.application ?: '',
                appVersion: extended.appVersion ?: '',
                pages: extended.isSetPages() ? extended.pages : null,
                words: extended.isSetWords() ? extended.words : null,
                titlesOfParts: extended.isSetTitlesOfParts(),
                company: extended.company ?: '',
                manager: extended.manager ?: '',
                template: extended.template ?: '',
                hyperlinkBase: extended.hyperlinkBase ?: '',
                customCount: document.properties.customProperties.underlyingProperties.propertyList.size()
            ]
        }
    }
}
