package org.libprunus.document.word.template;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.libprunus.document.markdown.MarkdownShape;
import org.libprunus.document.template.syntax.ValuePosition;
import org.libprunus.document.word.structure.WordStory;
import org.libprunus.document.word.template.WordAnalysis.Analyzed;
import org.libprunus.document.word.template.WordAnalysis.Hosted;
import org.libprunus.document.word.template.WordAnalysis.Placed;
import org.libprunus.document.word.template.WordPlaceholders.Edit;
import org.libprunus.document.word.template.WordPlaceholders.Escape;
import org.libprunus.document.word.template.WordPlaceholders.Placeholder;
import org.libprunus.document.word.template.WordPlaceholders.Slot;
import org.libprunus.document.word.template.WordPlaceholders.Span;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;

final class WordFilling implements WordParts.Filler {
    private static final WordValues.Plain NOTHING = new WordValues.Plain("");

    private final Map<CTP, Hosted> hostedByXml;
    private final MarkdownTemplateLinks links = new MarkdownTemplateLinks();
    private final BooleanSupplier stop;

    private WordFilling(Map<CTP, Hosted> hostedByXml, BooleanSupplier stop) {
        this.stop = stop;
        this.hostedByXml = hostedByXml;
    }

    static boolean apply(Analyzed analyzed, WordValues.Ready ready, WordRepeatPlan.Layout plan, BooleanSupplier stop) {
        WordFilling filling = new WordFilling(plan.hosted(), stop);
        for (WordAnalysis.Part part : analyzed.parts()) {
            if (stop.getAsBoolean()) return false;
            WordParts.expand(
                    part.extent(),
                    ready.values().part(part.name()),
                    filling,
                    plan.references().getOrDefault(part.extent(), Map.of()));
        }
        for (Hosted hosted : analyzed.hosted()) {
            if (stop.getAsBoolean()) return false;
            if (hosted.hasSlots() && !plan.owned().contains(hosted.host().getCTP())) {
                filling.fillUnits(hosted.units(), hosted.placed(), ready.values());
            }
        }
        filling.links.finish();
        return !stop.getAsBoolean();
    }

    static Optional<ValuePosition> firstFootnoteOutsideBody(Analyzed analyzed, WordValues.Ready ready) {
        for (Hosted hosted : analyzed.hosted()) {
            for (Placed placed : hosted.placed()) {
                if (placed.site().location().story() == WordStory.BODY) {
                    continue;
                }
                var scopes = List.of(ready.values());
                for (Slot slot : placed.slots()) {
                    if (slot instanceof Placeholder placeholder
                            && placeholder.marker().kind()
                                    == org.libprunus.document.template.syntax.TemplateSegment.Kind.SCALAR_LIST) {
                        scopes = ready.values().part(placeholder.marker().name());
                        break;
                    }
                }
                for (var scope : scopes) {
                    if (scope.hiddenRow()) continue;
                    for (Slot slot : placed.slots()) {
                        if (insertion(slot, scope) instanceof WordValues.Parsed parsed
                                && parsed.markdown().holdsFootnotes()) return Optional.of(parsed.position());
                    }
                }
            }
        }
        return Optional.empty();
    }

    @Override
    public boolean stopped() {
        return stop.getAsBoolean();
    }

    @Override
    public void fill(CTP prototype, XWPFParagraph copy, WordValues item) {
        Hosted hosted = Objects.requireNonNull(hostedByXml.get(prototype));
        fillUnits(WordUnits.of(copy), hosted.placed(), item);
    }

    private void fillUnits(WordUnits units, List<Placed> placed, WordValues scope) {
        for (int index = 0; index < placed.size(); index++) {
            if (placed.get(index).slots().isEmpty()) continue;
            fill(units.units().get(index).paragraph(), placed.get(index), scope);
        }
        units.restore(links);
    }

    private void fill(XWPFParagraph paragraph, Placed placed, WordValues scope) {
        List<Edit> edits = new ArrayList<>(placed.slots().size());
        for (Slot slot : placed.slots()) {
            edits.add(new Edit(new Span(slot.start(), slot.end()), insertion(slot, scope)));
        }
        for (Edit edit : edits) {
            if (edit.insertion() instanceof WordValues.Parsed parsed
                    && parsed.markdown().shape() == MarkdownShape.BLOCK) {
                parsed.markdown().renderBlocks(paragraph);
                return;
            }
        }
        WordPlaceholders.apply(
                paragraph, placed.runStarts(), edits, placed.site().container());
    }

    private static WordValues.Inline insertion(Slot slot, WordValues scope) {
        return switch (slot) {
            case Escape _ -> NOTHING;
            case Placeholder placeholder ->
                switch (placeholder.marker().kind()) {
                    case TEXT, SCALAR_LIST -> scope.inline(placeholder.marker().name());
                    case PART_START, PART_END -> NOTHING;
                };
        };
    }
}
