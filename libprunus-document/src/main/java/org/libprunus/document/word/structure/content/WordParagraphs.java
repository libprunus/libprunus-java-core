package org.libprunus.document.word.structure.content;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.apache.poi.ooxml.POIXMLDocumentPart;
import org.apache.poi.xwpf.usermodel.IBody;
import org.apache.poi.xwpf.usermodel.XWPFComment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFEndnote;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFFootnote;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFHeaderFooter;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.word.structure.WordLocation;
import org.libprunus.document.word.structure.WordStory;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFtnEdn;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTHdrFtr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSdtBlock;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTbl;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTc;

public final class WordParagraphs {
    public enum Container {
        FLOW,
        CONTENT_CONTROL,
        HYPERLINK,
        SHARED_WITH_INLINE;

        public boolean enclosed() {
            return this == CONTENT_CONTROL || this == HYPERLINK;
        }
    }

    public record Site(XWPFParagraph paragraph, WordLocation location, Container container) {}

    public sealed interface Host {
        WordLocation location();

        record Paragraph(XWPFParagraph paragraph, WordLocation location, Container container) implements Host {}

        record UnsupportedBlock(WordLocation location) implements Host {}
    }

    private sealed interface Found {
        record Paragraph(XWPFParagraph paragraph, Container container) implements Found {}

        record Block(XmlObject element) implements Found {}
    }

    public record Wrappers(Map<CTP, XWPFParagraph> paragraphs, Map<CTTbl, XWPFTable> tables) {
        public static Wrappers of(IBody body) {
            Map<CTP, XWPFParagraph> paragraphs =
                    new IdentityHashMap<>(body.getParagraphs().size());
            body.getParagraphs().forEach(paragraph -> paragraphs.put(paragraph.getCTP(), paragraph));
            Map<CTTbl, XWPFTable> tables =
                    new IdentityHashMap<>(body.getTables().size());
            body.getTables().forEach(table -> tables.put(table.getCTTbl(), table));
            return new Wrappers(paragraphs, tables);
        }

        public XWPFParagraph paragraph(CTP xml) {
            return Objects.requireNonNull(paragraphs.get(xml));
        }

        public XWPFTable table(CTTbl xml) {
            return Objects.requireNonNull(tables.get(xml));
        }
    }

    private sealed interface Resolver {
        XWPFParagraph paragraph(CTP xml);

        XWPFTable table(CTTbl xml);

        record Indexed(Wrappers wrappers) implements Resolver {
            @Override
            public XWPFParagraph paragraph(CTP xml) {
                return wrappers.paragraph(xml);
            }

            @Override
            public XWPFTable table(CTTbl xml) {
                return wrappers.table(xml);
            }
        }

        record Fresh(IBody body) implements Resolver {
            @Override
            public XWPFParagraph paragraph(CTP xml) {
                return new XWPFParagraph(xml, body);
            }

            @Override
            public XWPFTable table(CTTbl xml) {
                return new XWPFTable(xml, body, false);
            }
        }
    }

    private sealed interface Frame {
        record Children(IBody body, Resolver resolver, Container within, Iterator<XmlObject> remaining)
                implements Frame {
            static Children of(IBody body, XmlObject container) {
                return new Children(
                        body,
                        new Resolver.Indexed(Wrappers.of(body)),
                        Container.FLOW,
                        childrenOf(container).iterator());
            }
        }

        record Rows(Iterator<XWPFTableRow> remaining, Container within) implements Frame {}

        record Cells(Iterator<XWPFTableCell> remaining, Container within) implements Frame {}
    }

    private enum Listing {
        FILLED,
        UNFILLED
    }

    private static final class Hosting {
        private final List<Host> hosts = new ArrayList<>();

        void add(Listing listing, IBody body, XmlObject container, WordSections.Placement placement) {
            int paragraphs = 0;
            for (Found each : walked(Frame.Children.of(body, container))) {
                switch (each) {
                    case Found.Paragraph paragraph -> {
                        paragraphs++;
                        @Nullable
                        Host host = switch (listing) {
                            case FILLED ->
                                new Host.Paragraph(
                                        paragraph.paragraph(),
                                        locationOf(placement, paragraphs),
                                        paragraph.container());
                            case UNFILLED ->
                                WordMarkers.inUnwalkedContent(
                                                paragraph.paragraph().getCTP())
                                        ? new Host.UnsupportedBlock(locationOf(placement, paragraphs))
                                        : null;
                        };
                        if (host != null) {
                            hosts.add(host);
                        }
                    }
                    case Found.Block block -> {
                        if (WordMarkers.inUnwalkedContent(block.element())) {
                            hosts.add(new Host.UnsupportedBlock(locationOf(placement, ++paragraphs)));
                        }
                    }
                }
            }
        }

        private static WordLocation locationOf(WordSections.Placement placement, int paragraph) {
            return new WordLocation(placement.story(), placement.storyNumber(), paragraph);
        }
    }

    private WordParagraphs() {}

    // Notes and comments are never filled; they are listed after the footers so that a marker in one is refused.
    public static List<Host> hosts(XWPFDocument document) {
        Hosting hosting = new Hosting();
        hosting.add(
                Listing.FILLED,
                document,
                document.getDocument().getBody(),
                new WordSections.Placement(WordStory.BODY, 1));
        Map<POIXMLDocumentPart, WordSections.Placement> sections = WordSections.of(document);
        for (XWPFHeader header : document.getHeaderList()) {
            hosting.add(
                    Listing.FILLED,
                    header,
                    header._getHdrFtr(),
                    sections.getOrDefault(header, WordSections.unreferencedHeader()));
        }
        for (XWPFFooter footer : document.getFooterList()) {
            hosting.add(
                    Listing.FILLED,
                    footer,
                    footer._getHdrFtr(),
                    sections.getOrDefault(footer, WordSections.unreferencedFooter()));
        }
        int numbered = 0;
        for (XWPFFootnote footnote : document.getFootnotes()) {
            CTFtnEdn xml = footnote.getCTFtnEdn();
            hosting.add(
                    Listing.UNFILLED,
                    footnote,
                    xml,
                    new WordSections.Placement(WordStory.FOOTNOTE, WordNotes.isUserNote(xml) ? ++numbered : 0));
        }
        numbered = 0;
        for (XWPFEndnote endnote : document.getEndnotes()) {
            CTFtnEdn xml = endnote.getCTFtnEdn();
            hosting.add(
                    Listing.UNFILLED,
                    endnote,
                    xml,
                    new WordSections.Placement(WordStory.ENDNOTE, WordNotes.isUserNote(xml) ? ++numbered : 0));
        }
        XWPFComment[] comments = document.getComments();
        if (comments != null) {
            for (int index = 0; index < comments.length; index++) {
                hosting.add(
                        Listing.UNFILLED,
                        comments[index],
                        comments[index].getCtComment(),
                        new WordSections.Placement(WordStory.COMMENT, index + 1));
            }
        }
        return hosting.hosts;
    }

    public static List<XWPFParagraph> paragraphsOf(XWPFTable table) {
        return paragraphsIn(walked(new Frame.Rows(table.getRows().iterator(), Container.FLOW)));
    }

    public static List<XWPFParagraph> paragraphsOf(XWPFTableCell cell) {
        return paragraphsIn(walked(new Frame.Cells(List.of(cell).iterator(), Container.FLOW)));
    }

    public static List<XWPFParagraph> paragraphsOf(XWPFTableRow row) {
        return paragraphsIn(walked(new Frame.Cells(row.getTableCells().iterator(), Container.FLOW)));
    }

    public static List<XWPFParagraph> paragraphsOf(IBody body, CTSdtBlock control) {
        Deque<Frame> pending = new ArrayDeque<>();
        enter(pending, body, control);
        return paragraphsIn(walk(pending));
    }

    public static List<XmlObject> childrenOf(XmlObject container) {
        List<XmlObject> children = new ArrayList<>();
        try (XmlCursor cursor = container.newCursor()) {
            cursor.selectPath("./*");
            while (cursor.toNextSelection()) {
                children.add(cursor.getObject());
            }
        }
        return children;
    }

    public static void removeXml(XmlObject element) {
        try (XmlCursor cursor = element.newCursor()) {
            cursor.removeXml();
        }
    }

    public static void remove(XWPFParagraph paragraph) {
        removeXml(paragraph.getCTP());
        keepNonEmpty(paragraph.getBody());
    }

    public static void remove(XWPFTable table) {
        removeXml(table.getCTTbl());
        keepNonEmpty(table.getBody());
    }

    public static void removeAll(IBody body, List<XWPFParagraph> paragraphs, List<XWPFTable> tables) {
        paragraphs.forEach(paragraph -> removeXml(paragraph.getCTP()));
        tables.forEach(table -> removeXml(table.getCTTbl()));
        keepNonEmpty(body);
    }

    // A cell, header or footer without a block element is a corrupt document.
    private static void keepNonEmpty(IBody body) {
        switch (body) {
            case XWPFTableCell cell -> {
                CTTc xml = cell.getCTTc();
                if (xml.sizeOfPArray() == 0 && xml.sizeOfTblArray() == 0 && xml.sizeOfSdtArray() == 0) {
                    xml.addNewP();
                }
            }
            case XWPFHeaderFooter headerFooter -> {
                CTHdrFtr xml = headerFooter._getHdrFtr();
                if (xml.sizeOfPArray() == 0 && xml.sizeOfTblArray() == 0 && xml.sizeOfSdtArray() == 0) {
                    xml.addNewP();
                }
            }
            default -> {}
        }
    }

    private static List<XWPFParagraph> paragraphsIn(List<Found> found) {
        List<XWPFParagraph> paragraphs = new ArrayList<>(found.size());
        for (Found each : found) {
            if (each instanceof Found.Paragraph paragraph) {
                paragraphs.add(paragraph.paragraph());
            }
        }
        return paragraphs;
    }

    private static List<Found> walked(Frame start) {
        Deque<Frame> pending = new ArrayDeque<>();
        pending.push(start);
        return walk(pending);
    }

    private static void enter(Deque<Frame> pending, IBody body, CTSdtBlock control) {
        if (control.getSdtContent() != null) {
            pending.push(new Frame.Children(
                    body,
                    new Resolver.Fresh(body),
                    Container.CONTENT_CONTROL,
                    childrenOf(control.getSdtContent()).iterator()));
        }
    }

    // Walks the XML, not the library's body elements, which hold no paragraphs of content controls. The nesting depth
    // of a template is unbounded, so the walk keeps its own stack.
    private static List<Found> walk(Deque<Frame> pending) {
        List<Found> found = new ArrayList<>();
        while (!pending.isEmpty()) {
            switch (pending.peek()) {
                case Frame.Rows rows -> {
                    if (rows.remaining().hasNext()) {
                        pending.push(new Frame.Cells(
                                rows.remaining().next().getTableCells().iterator(), rows.within()));
                    } else {
                        pending.pop();
                    }
                }
                case Frame.Cells cells -> {
                    if (cells.remaining().hasNext()) {
                        XWPFTableCell cell = cells.remaining().next();
                        pending.push(new Frame.Children(
                                cell,
                                new Resolver.Indexed(Wrappers.of(cell)),
                                cells.within(),
                                childrenOf(cell.getCTTc()).iterator()));
                    } else {
                        pending.pop();
                    }
                }
                case Frame.Children children -> {
                    if (children.remaining().hasNext()) {
                        descend(pending, children, children.remaining().next(), found);
                    } else {
                        pending.pop();
                    }
                }
            }
        }
        return found;
    }

    private static void descend(Deque<Frame> pending, Frame.Children parent, XmlObject child, List<Found> found) {
        switch (child) {
            case CTP paragraph ->
                found.add(new Found.Paragraph(parent.resolver().paragraph(paragraph), parent.within()));
            case CTTbl table ->
                pending.push(
                        new Frame.Rows(parent.resolver().table(table).getRows().iterator(), parent.within()));
            case CTSdtBlock control -> enter(pending, parent.body(), control);
            default -> found.add(new Found.Block(child));
        }
    }
}
