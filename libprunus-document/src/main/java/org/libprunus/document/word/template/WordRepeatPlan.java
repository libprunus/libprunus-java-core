package org.libprunus.document.word.template;

import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.xmlbeans.XmlObject;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownShape;
import org.libprunus.document.template.TemplateValue;
import org.libprunus.document.template.TemplateValues;
import org.libprunus.document.template.mapping.TemplateValueMapping;
import org.libprunus.document.template.mapping.ValueConsumption;
import org.libprunus.document.template.mapping.ValueUse;
import org.libprunus.document.template.syntax.ValuePosition;
import org.libprunus.document.word.inspection.WordPlacementRefusal;
import org.libprunus.document.word.packagefile.WordExpansionBudget;
import org.libprunus.document.word.packagefile.WordExpansionBudget.Cost;
import org.libprunus.document.word.structure.WordLocation;
import org.libprunus.document.word.structure.content.WordElement;
import org.libprunus.document.word.structure.content.WordParagraphs;
import org.libprunus.document.word.value.WordValueRefusal;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;

final class WordRepeatPlan {
    record Layout(
            Map<CTP, WordAnalysis.Hosted> hosted,
            Set<CTP> owned,
            Map<WordParts.Extent, Map<WordValues, WordRepeatReferences.Copy>> references) {}

    private final Map<CTP, WordAnalysis.Hosted> hosted;
    private final Set<CTP> owned = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<WordParts.Extent, Map<WordValues, WordRepeatReferences.Copy>> references =
            new IdentityHashMap<>();
    private final Set<ValuePosition> misplaced = new HashSet<>();
    private final WordExpansionBudget budget;
    private @Nullable WordLocation repeating;

    private final LinkedHashSet<ValueConsumption.Use> uses = new LinkedHashSet<>();
    private final TemplateValueMapping.@Nullable Mapped mapping;

    WordRepeatPlan(
            WordAnalysis.Analyzed analyzed, WordExpansionBudget budget, TemplateValueMapping.@Nullable Mapped mapping) {
        this.mapping = mapping;
        this.hosted = analyzed.hostedByXml();
        this.budget = budget;
    }

    Optional<WordFill.Failure> preflight(
            WordAnalysis.Analyzed analyzed,
            WordValues.Ready ready,
            TemplateValues values,
            String hiddenLiteral,
            BooleanSupplier stop) {
        for (var part : analyzed.parts()) {
            if (stop.getAsBoolean()) return Optional.of(new WordFill.Cancelled());
            repeating = part.location();
            var items = ready.values().part(part.name());
            if (!(values.value(part.name()) instanceof TemplateValue.Scalar.Hidden)) {
                use(ValuePosition.ROOT.member(part.name()), ValueUse.REPEAT_COUNT);
            }
            int visible = 0;
            for (var item : items) {
                if (!item.hiddenRow()) visible++;
            }
            final int visibleCopies = visible;
            var extent = part.extent();
            chargePlaceholders(extent, items.size() - visibleCopies, hiddenLiteral);
            var prototypeReferences = new WordRepeatReferences();
            Consumer<XmlObject> examine = prototype -> {
                budget.copy(prototype, visibleCopies);
                prototypeReferences.examine(prototype);
            };
            if (extent instanceof WordParts.SingleRow single && visibleCopies < items.size()) {
                for (var cell : single.slice()) examine.accept(cell.getCTTc());
            } else {
                prototypes(extent, examine);
            }
            boolean safe =
                    visibleCopies == 0 ? prototypeReferences.canRemove() : prototypeReferences.canCopy(visibleCopies);
            if (!safe) {
                return Optional.of(
                        new WordFill.Misplaced(WordPlacementRefusal.UNSAFE_REFERENCE_TOPOLOGY, part.location()));
            }
            if (prototypeReferences.needsMapping() && visibleCopies > 1) {
                Map<WordValues, WordRepeatReferences.Copy> copies = new IdentityHashMap<>();
                boolean first = true;
                for (var item : items) {
                    if (item.hiddenRow()) continue;
                    if (first) {
                        first = false;
                        continue;
                    }
                    copies.put(item, prototypeReferences.next(ready.identities(), budget));
                }
                references.put(extent, copies);
            }
            var paragraphs = WordParts.owned(extent);
            owned.addAll(paragraphs);
            var prototypes = paragraphs.stream()
                    .map(hosted::get)
                    .filter(paragraph -> paragraph != null && paragraph.hasSlots())
                    .toList();
            for (var item : items) {
                if (stop.getAsBoolean()) return Optional.of(new WordFill.Cancelled());
                if (!item.hiddenRow()) prototypes.forEach(prototype -> check(prototype, item));
            }
        }
        repeating = null;
        for (var paragraph : analyzed.hosted()) {
            if (stop.getAsBoolean()) return Optional.of(new WordFill.Cancelled());
            if (!owned.contains(paragraph.host().getCTP())) check(paragraph, ready.values());
        }
        return ready.blockPositions().stream()
                .filter(misplaced::contains)
                .findFirst()
                .map(path -> WordFill.Unfilled.at(WordValueRefusal.BLOCKS_NOT_ALONE, path));
    }

    Optional<WordLocation> repeat() {
        return Optional.ofNullable(repeating);
    }

    Layout layout() {
        return new Layout(hosted, owned, references);
    }

    ValueConsumption consumption() {
        return new ValueConsumption(List.copyOf(uses));
    }

    private void use(ValuePosition position, ValueUse purpose) {
        var use = new ValueConsumption.Use(position, purpose);
        if (!uses.contains(use)) {
            budget.charge(new Cost(1, 0), 1);
            uses.add(use);
        }
    }

    private void chargePlaceholders(WordParts.Extent extent, int count, String hiddenLiteral) {
        if (count == 0) return;
        budget.charge(new Cost(4, 256 + WordExpansionBudget.escapedBytes(hiddenLiteral)), count);
        var cells = switch (extent) {
            case WordParts.SingleRow single -> single.slice();
            case WordParts.Rows rows -> rows.markers().start().getTableCells();
            case WordParts.ListParagraph ignored -> null;
            case WordParts.Paragraphs ignored -> null;
        };
        if (cells == null) return;
        budget.charge(new Cost(1, 128), count);
        for (var cell : cells) {
            budget.charge(new Cost(3, 256), count);
            var properties = cell.getCTTc().getTcPr();
            if (properties != null && properties.isSetGridSpan()) budget.copy(properties.getGridSpan(), count);
        }
    }

    private static void prototypes(WordParts.Extent extent, Consumer<XmlObject> action) {
        switch (extent) {
            case WordParts.ListParagraph list -> action.accept(list.paragraph().getCTP());
            case WordParts.Paragraphs span -> {
                for (var piece : span.pieces()) {
                    XmlObject prototype = switch (piece) {
                        case WordParts.ParagraphPiece paragraph ->
                            paragraph.paragraph().getCTP();
                        case WordParts.TablePiece table -> table.table().getCTTbl();
                        case WordParts.RawPiece raw -> raw.element();
                    };
                    action.accept(prototype);
                }
            }
            case WordParts.SingleRow single -> action.accept(single.row().getCtRow());
            case WordParts.Rows rows -> {
                var all = rows.table().getRows();
                int end = all.indexOf(rows.markers().end());
                for (int index = all.indexOf(rows.markers().start()) + 1; index < end; index++) {
                    action.accept(all.get(index).getCtRow());
                }
            }
        }
    }

    private void check(WordAnalysis.Hosted paragraph, WordValues values) {
        for (int index = 0; index < paragraph.placed().size(); index++) {
            var placed = paragraph.placed().get(index);
            var slots = placed.slots();
            if (slots.isEmpty()) continue;
            var runs = paragraph.units().units().get(index).runs();
            int runIndex = 0;
            for (var slot : slots) {
                budget.charge(new Cost(1, 0), 1);
                if (!(slot instanceof WordPlaceholders.Placeholder placeholder)
                        || placeholder.marker().kind()
                                        != org.libprunus.document.template.syntax.TemplateSegment.Kind.TEXT
                                && placeholder.marker().kind()
                                        != org.libprunus.document.template.syntax.TemplateSegment.Kind.SCALAR_LIST)
                    continue;
                while (placed.runStarts()[runIndex + 1] <= slot.start()) runIndex++;
                var properties = runs.get(runIndex).getCTR().getRPr();
                if (properties != null) budget.copy(properties, 1);
                int lastRun = runIndex;
                while (placed.runStarts()[lastRun + 1] < slot.end()) lastRun++;
                var endProperties = runs.get(lastRun).getCTR().getRPr();
                if (endProperties != null) budget.copy(endProperties, 1);
                var value = values.slot(placeholder.marker().name());
                if (value.visible()) {
                    use(value.position(), ValueUse.INSERTED);
                    if (mapping != null)
                        mapping.governingIntent(value.position()).ifPresent(at -> use(at, ValueUse.EFFECTIVE_INTENT));
                }
                switch (value.inline()) {
                    case WordValues.Plain plain -> {
                        long lines = plain.text().lines().count() + 1;
                        budget.charge(
                                new Cost(2 * lines, 64 * lines + WordExpansionBudget.escapedBytes(plain.text())), 1);
                        if (properties != null) budget.copy(properties, lines);
                    }
                    case WordValues.Parsed parsed -> {
                        if (parsed.markdown().shape() == MarkdownShape.BLOCK && !alone(paragraph.host(), placed, slot))
                            misplaced.add(parsed.position());
                        parsed.markdown().charge(budget, properties);
                    }
                }
            }
        }
    }

    private static boolean alone(XWPFParagraph paragraph, WordAnalysis.Placed placed, WordPlaceholders.Slot slot) {
        if (placed.site().container() != WordParagraphs.Container.FLOW
                || placed.slots().size() != 1
                || !WordElement.holdsOnlyText(paragraph.getCTP())) return false;
        String text = WordRunText.spans(paragraph.getRuns()).text();
        return text.substring(0, slot.start()).isBlank()
                && text.substring(slot.end()).isBlank();
    }
}
