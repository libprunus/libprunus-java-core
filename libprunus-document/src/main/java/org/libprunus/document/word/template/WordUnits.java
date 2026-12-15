package org.libprunus.document.word.template;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import org.apache.poi.xwpf.usermodel.IRunBody;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.word.structure.content.WordElement;
import org.libprunus.document.word.structure.content.WordParagraphs;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSdtContentRun;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSdtRun;
import org.w3c.dom.Element;

// POI omits inline control runs from the paragraph run list and can insert runs outside their link or control.
// Edit detached stretches so restore() preserves the original container.
final class WordUnits {
    enum Role {
        WHOLE,
        STRETCH,
        CONTROL_CONTENT,
        HYPERLINK_CONTENT
    }

    final class Unit {
        private final Role role;
        private final List<XmlObject> originals;
        private @Nullable XWPFParagraph editable;

        Unit(Role role, List<XmlObject> originals) {
            this.role = role;
            this.originals = originals;
        }

        Role role() {
            return role;
        }

        List<XWPFRun> runs() {
            if (role == Role.WHOLE) return host.getRuns();
            List<XWPFRun> runs = new ArrayList<>();
            for (XmlObject original : originals) {
                if (original instanceof CTR run) runs.add(new XWPFRun(run, (IRunBody) host));
            }
            return runs;
        }

        XWPFParagraph paragraph() {
            if (role == Role.WHOLE) return host;
            if (editable == null) {
                CTP shadow = CTP.Factory.newInstance();
                try (XmlCursor into = shadow.newCursor()) {
                    into.toEndToken();
                    for (XmlObject child : originals) {
                        try (XmlCursor from = child.newCursor()) {
                            from.copyXml(into);
                        }
                    }
                }
                editable = new XWPFParagraph(shadow, host.getBody());
                detached.add(new Detached(originals, shadow, role));
            }
            return editable;
        }
    }

    private record Level(Role role, Iterator<XmlObject> remaining, List<XmlObject> stretch) {
        static Level of(XmlObject container, Role role) {
            return new Level(role, WordParagraphs.childrenOf(container).iterator(), new ArrayList<>());
        }
    }

    private record Detached(List<XmlObject> originals, CTP shadow, Role role) {}

    private final List<Unit> units = new ArrayList<>();
    private final List<Detached> detached = new ArrayList<>();
    private final XWPFParagraph host;

    private WordUnits(XWPFParagraph host) {
        this.host = host;
    }

    static WordUnits of(XWPFParagraph host) {
        WordUnits units = new WordUnits(host);
        if (WordParagraphs.childrenOf(host.getCTP()).stream().anyMatch(WordUnits::leavesStretch)) {
            units.cut(host.getCTP(), Role.STRETCH);
        } else {
            units.units.add(units.new Unit(Role.WHOLE, List.of()));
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

    void restore(MarkdownTemplateLinks links) {
        var touched = new LinkedHashSet<Element>();
        for (Detached each : detached) {
            if (each.role() == Role.HYPERLINK_CONTENT) {
                touched.add((Element) each.originals().getFirst().getDomNode().getParentNode());
            }
            try (XmlCursor from = each.shadow().newCursor();
                    XmlCursor before = each.originals().get(0).newCursor()) {
                from.moveXmlContents(before);
            }
            each.originals().forEach(WordParagraphs::removeXml);
        }
        touched.forEach(outer -> links.rebuild(outer, host.getPart().getPackagePart()));
    }

    // POI lists the runs of a field, a tracked change or a smart tag as the paragraph's own, so every child that is
    // neither a run, a mark nor a container the walk enters ends the stretch before it.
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
        units.add(new Unit(role, List.copyOf(stretch)));
        stretch.clear();
    }
}
