package org.libprunus.document.word.structure.content;

import java.util.IdentityHashMap;
import java.util.Map;
import org.apache.poi.ooxml.POIXMLDocumentPart;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.xmlbeans.XmlObject;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.word.structure.WordStory;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBody;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTHdrFtrRef;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STHdrFtr;

final class WordSections {
    record Placement(WordStory story, int storyNumber) {}

    private enum Kind {
        HEADER(WordStory.HEADER_DEFAULT, WordStory.HEADER_FIRST, WordStory.HEADER_EVEN),
        FOOTER(WordStory.FOOTER_DEFAULT, WordStory.FOOTER_FIRST, WordStory.FOOTER_EVEN);

        private final WordStory byDefault;
        private final WordStory first;
        private final WordStory even;

        Kind(WordStory byDefault, WordStory first, WordStory even) {
            this.byDefault = byDefault;
            this.first = first;
            this.even = even;
        }

        WordStory story(STHdrFtr.@Nullable Enum type) {
            if (type == STHdrFtr.FIRST) {
                return first;
            }
            return type == STHdrFtr.EVEN ? even : byDefault;
        }
    }

    private WordSections() {}

    static Placement unreferencedHeader() {
        return new Placement(WordStory.HEADER_DEFAULT, 0);
    }

    static Placement unreferencedFooter() {
        return new Placement(WordStory.FOOTER_DEFAULT, 0);
    }

    private record Registry(XWPFDocument document, Map<POIXMLDocumentPart, Placement> placements) {}

    // A part several sections reference is placed at the first; the last section is the body's own.
    static Map<POIXMLDocumentPart, Placement> of(XWPFDocument document) {
        Registry registry = new Registry(document, new IdentityHashMap<>());
        if (document.getHeaderList().isEmpty() && document.getFooterList().isEmpty()) {
            return registry.placements();
        }
        CTBody body = document.getDocument().getBody();
        int section = 0;
        for (XmlObject child : WordParagraphs.childrenOf(body)) {
            if (child instanceof CTP paragraph
                    && paragraph.isSetPPr()
                    && paragraph.getPPr().isSetSectPr()) {
                record(registry, paragraph.getPPr().getSectPr(), ++section);
            }
        }
        if (body.isSetSectPr()) {
            record(registry, body.getSectPr(), ++section);
        }
        return registry.placements();
    }

    private static void record(Registry registry, CTSectPr properties, int section) {
        for (CTHdrFtrRef reference : properties.getHeaderReferenceList()) {
            place(registry, reference, Kind.HEADER, section);
        }
        for (CTHdrFtrRef reference : properties.getFooterReferenceList()) {
            place(registry, reference, Kind.FOOTER, section);
        }
    }

    private static void place(Registry registry, CTHdrFtrRef reference, Kind kind, int section) {
        registry.placements()
                .putIfAbsent(
                        registry.document().getRelationById(reference.getId()),
                        new Placement(kind.story(reference.getType()), section));
    }
}
