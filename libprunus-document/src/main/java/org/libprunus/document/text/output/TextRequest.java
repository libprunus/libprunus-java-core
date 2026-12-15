package org.libprunus.document.text.output;

import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.template.mapping.HiddenText;
import org.libprunus.document.template.mapping.ValueTree;
import org.libprunus.document.text.report.FrozenReportSection;

final class TextRequest {
    enum Scope {
        STRICT,
        LAYOUT
    }

    final TextTemplate template;
    final ValueTree tree;
    final TextLimits limits;
    final TextOutputKind output;
    final HiddenText hiddenText;
    final Scope scope;
    final OptionalInt sectionOrdinal;
    final List<ReportSection> sections;
    final BooleanSupplier cancelled;

    private TextRequest(Builder builder) {
        template = Objects.requireNonNull(builder.template);
        tree = Objects.requireNonNull(builder.tree);
        limits = builder.limits;
        output = builder.output;
        hiddenText = builder.hiddenText;
        scope = builder.scope;
        sectionOrdinal = builder.sectionOrdinal;
        sections = List.copyOf(builder.sections);
        cancelled = builder.cancelled;
        if (scope == Scope.STRICT && sectionOrdinal.isPresent())
            throw new IllegalArgumentException("Expected a layout");
        int previous = -1;
        for (var section : sections) {
            if (section.sectionOrdinal <= previous || !matches(section.content)) {
                throw new IllegalArgumentException("Invalid report section order or format");
            }
            previous = section.sectionOrdinal;
        }
    }

    private boolean matches(FrozenReportSection section) {
        return switch (output) {
            case PLAIN_TEXT -> section instanceof FrozenReportSection.Plain;
            case MARKDOWN_SOURCE -> section instanceof FrozenReportSection.Markdown;
        };
    }

    public record ReportSection(int sectionOrdinal, FrozenReportSection content) {
        public ReportSection {
            validateOrdinal(sectionOrdinal);
            Objects.requireNonNull(content);
        }
    }

    static void validateOrdinal(int ordinal) {
        if (ordinal < 0) throw new IllegalArgumentException("Negative report section ordinal");
    }

    public static Builder builder() {
        return new Builder(Scope.STRICT);
    }

    public static Builder layout() {
        return new Builder(Scope.LAYOUT);
    }

    public static final class Builder {
        private final Scope scope;
        private @Nullable TextTemplate template;
        private @Nullable ValueTree tree;
        private TextLimits limits = TextLimits.builder().build();
        private TextOutputKind output;
        private HiddenText hiddenText = HiddenText.DEFAULT;
        private OptionalInt sectionOrdinal = OptionalInt.empty();
        private List<ReportSection> sections = List.of();
        private BooleanSupplier cancelled = () -> false;

        private Builder(Scope scope) {
            this.scope = scope;
            output = scope == Scope.LAYOUT ? TextOutputKind.MARKDOWN_SOURCE : TextOutputKind.PLAIN_TEXT;
        }

        public Builder template(TextTemplate template) {
            this.template = Objects.requireNonNull(template);
            return this;
        }

        public Builder tree(ValueTree tree) {
            this.tree = Objects.requireNonNull(tree);
            return this;
        }

        public Builder limits(TextLimits limits) {
            this.limits = Objects.requireNonNull(limits);
            return this;
        }

        public Builder output(TextOutputKind output) {
            this.output = Objects.requireNonNull(output);
            return this;
        }

        public Builder hiddenText(HiddenText hiddenText) {
            this.hiddenText = Objects.requireNonNull(hiddenText);
            return this;
        }

        public Builder reportSectionOrdinal(int ordinal) {
            validateOrdinal(ordinal);
            sectionOrdinal = OptionalInt.of(ordinal);
            return this;
        }

        public Builder reportSections(List<ReportSection> sections) {
            this.sections = Objects.requireNonNull(sections);
            return this;
        }

        public Builder cancelled(BooleanSupplier cancelled) {
            this.cancelled = Objects.requireNonNull(cancelled);
            return this;
        }

        public TextRequest build() {
            return new TextRequest(this);
        }
    }
}
