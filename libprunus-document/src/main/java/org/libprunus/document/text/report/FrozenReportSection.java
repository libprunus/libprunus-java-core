package org.libprunus.document.text.report;

import org.libprunus.document.markdown.MarkdownSource;
import org.libprunus.document.template.mapping.ValueConsumption;

public sealed interface FrozenReportSection {
    ValueConsumption consumption();

    long planUnits();

    long markdownSourceCharacters();

    final class Plain extends Frozen implements FrozenReportSection {
        private final String text;

        public Plain(String text, ValueConsumption consumption, MarkdownSource.SectionCost cost) {
            super(consumption, cost);
            this.text = text;
        }

        public String text() {
            return text;
        }
    }

    final class Markdown extends Frozen implements FrozenReportSection {
        private final MarkdownSource.Section section;

        public Markdown(MarkdownSource.Section section, ValueConsumption consumption, MarkdownSource.SectionCost cost) {
            super(consumption, cost);
            this.section = section;
        }

        public MarkdownSource.Section section() {
            return section;
        }
    }

    final class Word extends Frozen implements FrozenReportSection {
        private final String source;

        public Word(String source, ValueConsumption consumption, MarkdownSource.SectionCost cost) {
            super(consumption, cost);
            this.source = source;
        }

        public String source() {
            return source;
        }
    }

    abstract sealed class Frozen permits Plain, Markdown, Word {
        private final ValueConsumption consumption;
        private final MarkdownSource.SectionCost cost;

        Frozen(ValueConsumption consumption, MarkdownSource.SectionCost cost) {
            this.consumption = consumption;
            this.cost = cost;
        }

        public final ValueConsumption consumption() {
            return consumption;
        }

        public final long planUnits() {
            return cost.planUnits();
        }

        public final long markdownSourceCharacters() {
            return cost.markdownSourceCharacters();
        }
    }
}
