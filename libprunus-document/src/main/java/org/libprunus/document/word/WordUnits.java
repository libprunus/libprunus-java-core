package org.libprunus.document.word;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import org.apache.poi.xwpf.usermodel.IBody;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSdtContentRun;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSdtRun;

// The library lists no runs of an inline content control and places a new run beside the link or control that holds a
// run, so a paragraph that holds either, or a barrier, is cut into detached stretches that restore() puts back.
final class WordUnits {
    enum Role {
        WHOLE,
        STRETCH,
        CONTROL_CONTENT,
        HYPERLINK_CONTENT
    }

    record Unit(XWPFParagraph paragraph, Role role) {}

    private record Level(Role role, Iterator<XmlObject> remaining, List<XmlObject> stretch) {
        static Level of(XmlObject container, Role role) {
            return new Level(role, WordParagraphs.childrenOf(container).iterator(), new ArrayList<>());
        }
    }

    private record Detached(List<XmlObject> originals, CTP shadow) {}

    private final List<Unit> units = new ArrayList<>();
    private final List<Detached> detached = new ArrayList<>();
    private final IBody body;

    private WordUnits(IBody body) {
        this.body = body;
    }

    static WordUnits of(XWPFParagraph host) {
        WordUnits units = new WordUnits(host.getBody());
        if (WordParagraphs.childrenOf(host.getCTP()).stream().anyMatch(WordUnits::leavesStretch)) {
            units.cut(host.getCTP(), Role.STRETCH);
        } else {
            units.units.add(new Unit(host, Role.WHOLE));
        }
        return units;
    }

    private static boolean leavesStretch(XmlObject child) {
        WordElement element = WordElement.of(child);
        return !element.staysInStretch() && element != WordElement.PARAGRAPH_PROPERTIES;
    }

    List<Unit> units() {
        return units;
    }

    void restore() {
        for (Detached each : detached) {
            try (XmlCursor from = each.shadow().newCursor();
                    XmlCursor before = each.originals().get(0).newCursor()) {
                from.moveXmlContents(before);
            }
            each.originals().forEach(WordParagraphs::removeXml);
        }
    }

    // POI lists the runs of a field, a tracked change or a smart tag as the paragraph's own, so every child that is
    // neither a run, a mark nor a container the walk enters ends the stretch before it. Controls and hyperlinks nest
    // without a bound, so the walk keeps its own stack.
    private void cut(XmlObject root, Role rootRole) {
        Deque<Level> levels = new ArrayDeque<>();
        levels.push(Level.of(root, rootRole));
        while (!levels.isEmpty()) {
            Level level = levels.peek();
            if (!level.remaining().hasNext()) {
                detach(level.stretch(), level.role());
                levels.pop();
                continue;
            }
            XmlObject child = level.remaining().next();
            switch (level.role() == Role.HYPERLINK_CONTENT ? onlyRuns(child) : WordElement.of(child)) {
                case CONTROL -> {
                    detach(level.stretch(), level.role());
                    CTSdtContentRun content = ((CTSdtRun) child).getSdtContent();
                    if (content != null) {
                        levels.push(Level.of(content, Role.CONTROL_CONTENT));
                    }
                }
                case HYPERLINK -> {
                    detach(level.stretch(), level.role());
                    levels.push(Level.of(child, Role.HYPERLINK_CONTENT));
                }
                case PARAGRAPH_PROPERTIES -> {}
                case RUN, PROOF_ERROR, BOOKMARK_START, BOOKMARK_END ->
                    level.stretch().add(child);
                default -> detach(level.stretch(), level.role());
            }
        }
    }

    // The marker scan enters a hyperlink for its runs only.
    private static WordElement onlyRuns(XmlObject child) {
        WordElement element = WordElement.of(child);
        return element == WordElement.RUN ? element : WordElement.OTHER;
    }

    private void detach(List<XmlObject> stretch, Role role) {
        if (stretch.isEmpty()) {
            return;
        }
        CTP shadow = CTP.Factory.newInstance();
        try (XmlCursor into = shadow.newCursor()) {
            into.toEndToken();
            for (XmlObject child : stretch) {
                try (XmlCursor from = child.newCursor()) {
                    from.copyXml(into);
                }
            }
        }
        units.add(new Unit(new XWPFParagraph(shadow, body), role));
        detached.add(new Detached(List.copyOf(stretch), shadow));
        stretch.clear();
    }
}
