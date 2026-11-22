package org.libprunus.document.word;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.libprunus.document.word.WordAnalysis.Analyzed;
import org.libprunus.document.word.WordAnalysis.Hosted;
import org.libprunus.document.word.WordAnalysis.Placed;
import org.libprunus.document.word.WordPlaceholders.Edit;
import org.libprunus.document.word.WordPlaceholders.Escape;
import org.libprunus.document.word.WordPlaceholders.Placeholder;
import org.libprunus.document.word.WordPlaceholders.Slot;
import org.libprunus.document.word.WordPlaceholders.Span;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;

final class WordFilling {
    private static final WordValues.Plain NOTHING = new WordValues.Plain("");

    private final Map<CTP, Hosted> hostedByXml;
    private final Set<String> notAlone = new HashSet<>();

    private WordFilling(Map<CTP, Hosted> hostedByXml) {
        this.hostedByXml = hostedByXml;
    }

    static Optional<WordFill.Unfilled> apply(Analyzed analyzed, WordValues.Ready ready) {
        Optional<String> inStory = firstFootnoteOutsideBody(analyzed, ready);
        if (inStory.isPresent()) {
            return Optional.of(new WordFill.Unfilled(WordValueRefusal.FOOTNOTES_OUTSIDE_BODY, inStory.get()));
        }
        WordFilling filling = new WordFilling(analyzed.hostedByXml());
        Set<CTP> owned = Collections.newSetFromMap(new IdentityHashMap<>());
        for (WordAnalysis.Part part : analyzed.parts()) {
            owned.addAll(WordParts.owned(part.extent()));
        }
        for (WordAnalysis.Part part : analyzed.parts()) {
            WordParts.expand(part.extent(), ready.values().part(part.name()), filling::fillCopy);
        }
        for (Hosted hosted : analyzed.hosted()) {
            if (hosted.hasSlots() && !owned.contains(hosted.host().getCTP())) {
                filling.fillUnits(hosted.units(), hosted.placed(), ready.values());
            }
        }
        return ready.blockValues().stream()
                .filter(filling.notAlone::contains)
                .findFirst()
                .map(name -> new WordFill.Unfilled(WordValueRefusal.BLOCKS_NOT_ALONE, name));
    }

    private static Optional<String> firstFootnoteOutsideBody(Analyzed analyzed, WordValues.Ready ready) {
        for (Hosted hosted : analyzed.hosted()) {
            for (Placed placed : hosted.placed()) {
                if (placed.site().location().story() == WordStory.BODY) {
                    continue;
                }
                for (Slot slot : placed.slots()) {
                    if (insertion(slot, ready.values()) instanceof WordValues.Parsed parsed
                            && parsed.markdown().holdsFootnotes()) {
                        return Optional.of(parsed.name());
                    }
                }
            }
        }
        return Optional.empty();
    }

    private void fillCopy(CTP prototype, XWPFParagraph copy, WordValues item) {
        Hosted hosted = Objects.requireNonNull(hostedByXml.get(prototype));
        fillUnits(WordUnits.of(copy), hosted.placed(), item);
    }

    private void fillUnits(WordUnits units, List<Placed> placed, WordValues scope) {
        for (int index = 0; index < placed.size(); index++) {
            fill(units.units().get(index).paragraph(), placed.get(index), scope);
        }
        units.restore();
    }

    private void fill(XWPFParagraph paragraph, Placed placed, WordValues scope) {
        List<Edit> edits = new ArrayList<>(placed.slots().size());
        for (Slot slot : placed.slots()) {
            edits.add(new Edit(new Span(slot.start(), slot.end()), insertion(slot, scope)));
        }
        for (Edit edit : edits) {
            if (edit.insertion() instanceof WordValues.Parsed parsed
                    && parsed.markdown().shape() == MarkdownShape.BLOCK) {
                if (hasParagraphOfItsOwn(paragraph, placed, edits, edit)) {
                    parsed.markdown().renderBlocks(paragraph);
                } else {
                    notAlone.add(parsed.name());
                }
                return;
            }
        }
        WordPlaceholders.apply(
                paragraph, placed.runStarts(), edits, placed.site().container());
    }

    private static boolean hasParagraphOfItsOwn(XWPFParagraph paragraph, Placed placed, List<Edit> edits, Edit edit) {
        return placed.site().container() == WordParagraphs.Container.FLOW
                && edits.size() == 1
                && WordElement.holdsOnlyText(paragraph.getCTP())
                && othersBlank(WordRunText.spans(paragraph.getRuns()).text(), edit.span());
    }

    private static boolean othersBlank(String text, Span span) {
        return text.substring(0, span.start()).isBlank()
                && text.substring(span.end()).isBlank();
    }

    private static WordValues.Inline insertion(Slot slot, WordValues scope) {
        return switch (slot) {
            case Escape _ -> NOTHING;
            case Placeholder placeholder ->
                switch (placeholder.marker().kind()) {
                    case TEXT -> scope.inline(placeholder.marker().name());
                    case PART_START, PART_END -> NOTHING;
                };
        };
    }
}
