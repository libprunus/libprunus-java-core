package org.libprunus.document.markdown;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import org.libprunus.document.DocumentRefusal;
import org.libprunus.document.DocumentRefusal.Stage;
import org.libprunus.document.rendering.MarkdownRefusal;

@MarkdownInternal
public final class MarkdownSource {
    private MarkdownSource() {}

    public static Result plan(MarkdownTree template, List<Insertion> orderedInsertions, SectionAllowance allowance) {
        var builder = new MarkdownPlanBuilder(Objects.requireNonNull(allowance));
        try {
            builder.budget.checkCancellation();
            var insertions =
                    orderedInsertions.isEmpty() ? null : new MarkdownInsertionCursor(template, orderedInsertions);
            var blocks = new MarkdownSourceBlocks(builder, insertions);
            blocks.template(template);
            if (insertions != null) {
                insertions.complete();
            }
            return finish(builder, blocks);
        } catch (MarkdownPlanBuilder.Refused refused) {
            return refusal(refused.result, Stage.PLAN);
        }
    }

    public static Result planBlocks(List<BlockInput> orderedBlocks, SectionAllowance allowance) {
        var builder = new MarkdownPlanBuilder(Objects.requireNonNull(allowance));
        try {
            builder.budget.checkCancellation();
            var blocks = new MarkdownSourceBlocks(builder, null);
            blocks.blocks(orderedBlocks);
            return finish(builder, blocks);
        } catch (MarkdownPlanBuilder.Refused refused) {
            return refusal(refused.result, Stage.PLAN_BLOCKS);
        }
    }

    public static Detachment detach(Plan prepared, SectionAllowance allowance) {
        var budget = new MarkdownPlanBuilder.Reservations(Objects.requireNonNull(allowance));
        try {
            budget.checkCancellation();
            var parts = new ArrayList<MarkdownPart>();
            long characters = 0;
            var counted = new IdentityHashMap<String, Boolean>();
            for (var part : prepared.parts) {
                var frozen = part.detach(budget);
                characters = Math.addExact(characters, frozen.retainedCharacters(counted, budget));
                parts.add(frozen);
            }
            var retained = new SectionCost(prepared.units, characters);
            var section = new Section(List.copyOf(parts), retained);
            budget.checkCancellation();
            return new Detachment.Detached(section, retained);
        } catch (MarkdownPlanBuilder.Refused refused) {
            if (refused.result instanceof Result.Limited limited) {
                return new Detachment.Limited(limited.counter(), limited.bound());
            }
            return new Detachment.Cancelled();
        }
    }

    public static Composition compose(Plan main, List<PlacedSection> orderedSections, SectionAllowance allowance) {
        var budget = new MarkdownPlanBuilder.Reservations(Objects.requireNonNull(allowance));
        try {
            budget.checkCancellation();
            List<MarkdownPart> parts = main.parts;
            int identities = main.identities;
            long units = main.units;
            for (var placed : orderedSections) {
                budget.checkCancellation();
                var section = placed.section();
                boolean first = true;
                for (var part : section.parts) {
                    if (!part.hasBody()) {
                        continue;
                    }
                    if (first && !parts.isEmpty() && parts.getLast().hasBody()) {
                        budget.reserve(0);
                    }
                    if (parts == main.parts) {
                        parts = new ArrayList<>(main.parts);
                    }
                    units -= part.mappedIdentities();
                    var mapped = part.place(placed.sectionOrdinal(), identities, budget);
                    parts.add(mapped);
                    identities = Math.addExact(identities, mapped.labels().size());
                    first = false;
                }
                if (!first) {
                    units = Math.addExact(units, section.retained.planUnits());
                }
            }
            var plan = parts == main.parts
                    ? main
                    : new Plan(List.copyOf(parts), identities, Math.addExact(units, budget.units()));
            budget.checkCancellation();
            return new Composition.Ready(plan);
        } catch (MarkdownPlanBuilder.Refused refused) {
            if (refused.result instanceof Result.Limited limited) {
                return new Composition.Limited(limited.counter(), limited.bound());
            }
            return new Composition.Cancelled();
        }
    }

    public static void append(Plan plan, Consumer<String> fragments) {
        var writer = new MarkdownEmission.Writer(Objects.requireNonNull(fragments));
        boolean preceded = false;
        for (var part : plan.parts) {
            if (part.hasBody()) {
                if (preceded) {
                    writer.append("\n\n");
                }
                part.appendBody(writer);
                preceded = true;
            }
        }
        for (var part : plan.parts) {
            part.appendDefinitions(writer);
        }
        writer.finish();
    }

    static void appendVisible(Plan plan, Consumer<String> fragments) {
        var projection = new MarkdownVisible.Projection(fragments);
        for (var part : plan.parts) part.project(projection, 0, part.bodyEnd());
        projection.definitions(plan.parts);
    }

    private static Result.Ready finish(MarkdownPlanBuilder builder, MarkdownSourceBlocks blocks) {
        int bodyEnd = builder.emissions().size();
        blocks.definitions();
        var part = new MarkdownPart(builder, bodyEnd);
        var plan = new Plan(List.of(part), part.labels().size(), builder.budget.units());
        builder.budget.checkCancellation();
        return new Result.Ready(plan);
    }

    private static Result refusal(Result result, Stage stage) {
        switch (result) {
            case Result.Misplaced ignored -> DocumentRefusal.POSITION.log(stage);
            case Result.TemplateMisplaced ignored -> DocumentRefusal.POSITION.log(stage);
            case Result.Limited limited -> {
                var reason = switch (limited.counter()) {
                    case PLAN_UNITS -> DocumentRefusal.PLAN_UNITS;
                    case MARKDOWN_SOURCE_CHARACTERS -> DocumentRefusal.MARKDOWN_SOURCE_CHARACTERS;
                    case LINK_RECORDS, ENCODED_LINK_ADDRESS_BYTES ->
                        throw new IllegalStateException("Unexpected projection limit during planning");
                };
                reason.log(stage);
            }
            case Result.Cancelled ignored -> MarkdownRefusal.CANCELLED.log(stage);
            case Result.Ready ignored -> throw new IllegalStateException("A ready plan is not a refusal");
        }
        return result;
    }

    public sealed interface Insertion {
        record Text(MarkdownInsertions.At at, String text) implements Insertion {}

        record Markdown(MarkdownInsertions.At at, MarkdownTree tree) implements Insertion {}
    }

    public sealed interface BlockInput {
        record Literal(String text) implements BlockInput {}

        record Parsed(MarkdownTree tree) implements BlockInput {}
    }

    public sealed interface Result {
        record Ready(Plan plan) implements Result {}

        record Misplaced(int ordinal, int localOffset) implements Result {}

        record TemplateMisplaced() implements Result {}

        record Limited(SectionCounter counter, SectionBound bound) implements Result {}

        record Cancelled() implements Result {}
    }

    public record SectionCost(long planUnits, long markdownSourceCharacters) {
        static SectionCost forRecord(long markdownSourceCharacters) {
            return new SectionCost(1, markdownSourceCharacters);
        }
    }

    public enum SectionCounter {
        PLAN_UNITS,
        MARKDOWN_SOURCE_CHARACTERS,
        LINK_RECORDS,
        ENCODED_LINK_ADDRESS_BYTES
    }

    public enum SectionBound {
        INDIVIDUAL,
        BATCH;

        public static SectionBound binding(long batchRemaining, long individualRemaining) {
            return batchRemaining <= individualRemaining ? BATCH : INDIVIDUAL;
        }
    }

    public record SectionLimit(SectionCounter counter, SectionBound bound) {}

    public interface SectionAllowance {
        Optional<SectionLimit> reserve(SectionCost next);

        boolean cancelled();
    }

    public sealed interface Detachment {
        record Detached(Section section, SectionCost retained) implements Detachment {}

        record Limited(SectionCounter counter, SectionBound bound) implements Detachment {}

        record Cancelled() implements Detachment {}
    }

    public record PlacedSection(int sectionOrdinal, Section section) {
        public PlacedSection {
            Objects.requireNonNull(section);
            if (sectionOrdinal < 0) {
                throw new IllegalArgumentException("Negative section ordinal");
            }
        }
    }

    public sealed interface Composition {
        record Ready(Plan plan) implements Composition {}

        record Limited(SectionCounter counter, SectionBound bound) implements Composition {}

        record Cancelled() implements Composition {}
    }

    public static final class Plan {
        private final List<MarkdownPart> parts;
        private final int identities;
        private final long units;

        private Plan(List<MarkdownPart> parts, int identities, long units) {
            this.parts = parts;
            this.identities = identities;
            this.units = units;
        }
    }

    public static final class Section {
        private final List<MarkdownPart> parts;
        private final SectionCost retained;

        private Section(List<MarkdownPart> parts, SectionCost retained) {
            this.parts = parts;
            this.retained = retained;
        }
    }
}
