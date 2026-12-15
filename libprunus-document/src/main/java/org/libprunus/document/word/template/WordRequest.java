package org.libprunus.document.word.template;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.template.mapping.HiddenText;
import org.libprunus.document.template.mapping.ValueTree;
import org.libprunus.document.text.report.FrozenReportSection;
import org.libprunus.document.word.inspection.WordLimits;
import org.libprunus.document.word.packagefile.WordPolicy;

final class WordRequest {
    final WordTemplate template;
    final ValueTree tree;
    final WordPolicy policy;
    final WordLimits limits;
    final HiddenText hiddenText;
    final List<ReportSection> sections;
    final BooleanSupplier cancelled;

    private WordRequest(Builder builder) {
        template = Objects.requireNonNull(builder.template);
        tree = Objects.requireNonNull(builder.tree);
        limits = Objects.requireNonNull(builder.limits);
        policy = builder.policy;
        hiddenText = builder.hiddenText;
        sections = List.copyOf(builder.sections);
        int previous = -1;
        for (var section : sections) {
            if (section.sectionOrdinal() <= previous)
                throw new IllegalArgumentException("Invalid report section order");
            previous = section.sectionOrdinal();
        }
        var stop = builder.cancelled;
        cancelled = () -> Thread.currentThread().isInterrupted() || stop.getAsBoolean();
    }

    public record ReportSection(int sectionOrdinal, FrozenReportSection.Word content) {
        public ReportSection {
            if (sectionOrdinal < 0) throw new IllegalArgumentException("Negative report section ordinal");
            Objects.requireNonNull(content);
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private @Nullable WordTemplate template;
        private @Nullable ValueTree tree;
        private @Nullable WordLimits limits;
        private WordPolicy policy = WordPolicy.DEFAULT;
        private HiddenText hiddenText = HiddenText.DEFAULT;
        private List<ReportSection> sections = List.of();
        private BooleanSupplier cancelled = () -> false;

        private Builder() {}

        public Builder template(WordTemplate template) {
            this.template = Objects.requireNonNull(template);
            return this;
        }

        public Builder tree(ValueTree tree) {
            this.tree = Objects.requireNonNull(tree);
            return this;
        }

        public Builder limits(WordLimits limits) {
            this.limits = Objects.requireNonNull(limits);
            return this;
        }

        public Builder policy(WordPolicy policy) {
            this.policy = Objects.requireNonNull(policy);
            return this;
        }

        public Builder hiddenText(HiddenText hiddenText) {
            this.hiddenText = Objects.requireNonNull(hiddenText);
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

        public WordRequest build() {
            return new WordRequest(this);
        }
    }
}
