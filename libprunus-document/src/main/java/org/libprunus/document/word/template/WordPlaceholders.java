package org.libprunus.document.word.template;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.apache.poi.xwpf.usermodel.IRunBody;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.xmlbeans.XmlObject;
import org.libprunus.document.template.syntax.TemplateSegment;
import org.libprunus.document.word.markdown.content.WordRunInsertion;
import org.libprunus.document.word.structure.content.WordElement;
import org.libprunus.document.word.structure.content.WordParagraphs;
import org.libprunus.document.word.structure.content.WordParagraphs.Container;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTText;

final class WordPlaceholders {
    private static final String OPENING = "{{";

    sealed interface Slot permits Escape, Placeholder {
        int start();

        int end();
    }

    record Escape(int start) implements Slot {
        @Override
        public int end() {
            return start + 1;
        }
    }

    record Placeholder(TemplateSegment.Marker marker) implements Slot {
        @Override
        public int start() {
            return marker.start();
        }

        @Override
        public int end() {
            return marker.end();
        }
    }

    record Span(int start, int end) {}

    record Edit(Span span, WordValues.Inline insertion) {}

    private WordPlaceholders() {}

    static List<Slot> slots(String text, List<TemplateSegment> segments) {
        List<Slot> slots = new ArrayList<>();
        for (TemplateSegment segment : segments) {
            switch (segment) {
                case TemplateSegment.Marker marker -> slots.add(new Placeholder(marker));
                case TemplateSegment.Literal literal -> {
                    if (literal.text().length() != literal.end() - literal.start()) {
                        addEscapes(text, literal, slots);
                    }
                }
            }
        }
        return slots;
    }

    // One pass over the runs, each cut once at every edge of the edits that touch it. Everything is written as XML;
    // the paragraph's list of runs is read for the runs that existed before and is stale afterwards.
    static void apply(XWPFParagraph paragraph, int[] starts, List<Edit> edits, Container container) {
        List<XWPFRun> runs = paragraph.getRuns();
        int unfinished = 0;
        for (int run = 0; run < runs.size(); run++) {
            while (unfinished < edits.size() && edits.get(unfinished).span().end() <= starts[run]) {
                unfinished++;
            }
            int touching = unfinished;
            while (touching < edits.size() && edits.get(touching).span().start() < starts[run + 1]) {
                touching++;
            }
            if (touching > unfinished) {
                rewrite(
                        paragraph,
                        runs.get(run).getCTR(),
                        new Span(starts[run], starts[run + 1]),
                        edits.subList(unfinished, touching),
                        container);
            }
        }
    }

    // A placeholder spans only text, a rendered page break and the properties of its runs; any other child of a run
    // strictly inside a span would be deleted with it.
    static boolean enclosesContent(List<XWPFRun> runs, int[] starts, List<Slot> slots) {
        int slot = 0;
        for (int run = 0; run < runs.size() && slot < slots.size(); run++) {
            while (slot < slots.size() && slots.get(slot).end() <= starts[run]) {
                slot++;
            }
            if (slot == slots.size()) {
                return false;
            }
            if (slots.get(slot).start() >= starts[run + 1]) {
                continue;
            }
            int position = starts[run];
            for (XmlObject child : WordParagraphs.childrenOf(runs.get(run).getCTR())) {
                WordElement element = WordElement.of(child);
                if (element == WordElement.TEXT) {
                    position += ((CTText) child).getStringValue().length();
                } else if (element.isRunContent()) {
                    while (slot < slots.size() && slots.get(slot).end() <= position) {
                        slot++;
                    }
                    if (slot == slots.size()) {
                        return false;
                    }
                    if (slots.get(slot).start() < position) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static void rewrite(
            XWPFParagraph paragraph, CTR run, Span bounds, List<Edit> touching, Container container) {
        int[] inside = edgesInside(touching, bounds);
        boolean leading = touching.get(0).span().start() == bounds.start() && WordRunText.startsWithContent(run);
        int[] offsets = leading ? withLeadingEdge(inside) : inside;
        List<CTR> fragments = WordRunText.cut(run, offsets);
        int edit = 0;
        for (int index = leading ? 1 : 0; index < fragments.size(); index++) {
            int fragmentStart = index == 0 ? bounds.start() : bounds.start() + offsets[index - 1];
            while (touching.get(edit).span().end() <= fragmentStart && edit + 1 < touching.size()) {
                edit++;
            }
            Span span = touching.get(edit).span();
            if (span.start() <= fragmentStart && fragmentStart < span.end()) {
                CTR fragment = fragments.get(index);
                if (span.start() == fragmentStart) {
                    try (WordRunInsertion insertion = new WordRunInsertion(paragraph, fragment, container)) {
                        insert(insertion, paragraph, fragment, touching.get(edit));
                    }
                }
                WordRunText.removeText(fragment);
            }
        }
    }

    private static int[] edgesInside(List<Edit> touching, Span bounds) {
        int[] edges = new int[2 * touching.size()];
        int count = 0;
        for (Edit edit : touching) {
            for (int edge : new int[] {edit.span().start(), edit.span().end()}) {
                boolean inside = bounds.start() < edge && edge < bounds.end();
                if (inside && (count == 0 || edges[count - 1] != edge - bounds.start())) {
                    edges[count++] = edge - bounds.start();
                }
            }
        }
        return Arrays.copyOf(edges, count);
    }

    private static int[] withLeadingEdge(int[] edges) {
        int[] withLeading = new int[edges.length + 1];
        System.arraycopy(edges, 0, withLeading, 1, edges.length);
        return withLeading;
    }

    private static void addEscapes(String text, TemplateSegment.Literal literal, List<Slot> slots) {
        int index = literal.start();
        while (index < literal.end()) {
            if (text.charAt(index) == '\\' && text.startsWith(OPENING, index + 1)) {
                slots.add(new Escape(index));
                index += 1 + OPENING.length();
            } else {
                index++;
            }
        }
    }

    private static void insert(WordRunInsertion insertion, XWPFParagraph paragraph, CTR format, Edit edit) {
        switch (edit.insertion()) {
            case WordValues.Plain plain -> {
                if (!plain.text().isEmpty()) {
                    CTR run = insertion.newRun().getCTR();
                    if (format.isSetRPr()) {
                        run.setRPr((CTRPr) format.getRPr().copy());
                    }
                    WordRunText.appendText(run, plain.text());
                }
            }
            case WordValues.Parsed parsed ->
                parsed.markdown().renderInline(insertion, new XWPFRun(format, (IRunBody) paragraph));
        }
    }
}
