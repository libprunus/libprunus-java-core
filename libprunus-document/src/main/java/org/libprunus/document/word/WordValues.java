package org.libprunus.document.word;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.template.TemplateField;
import org.libprunus.document.template.TemplateValue;
import org.libprunus.document.template.TemplateValues;

final class WordValues {
    sealed interface Inline permits Plain, Parsed {}

    record Plain(String text) implements Inline {}

    record Parsed(String name, ParsedMarkdown markdown) implements Inline {}

    sealed interface Prepared permits Ready, Unready {}

    /**
     * Values ready to fill.
     *
     * @param values the values of the template's top level
     * @param blockValues the display paths of the Markdown values that hold blocks, in declaration then item order
     */
    record Ready(WordValues values, List<String> blockValues) implements Prepared {}

    record Unready(WordValueRefusal reason, String value) implements Prepared {}

    private record Pending(WordValues scope, String field, NamedValue value, boolean markdown) {}

    private sealed interface Step {
        record Done(Inline inline) implements Step {}

        record Failed(WordValueRefusal reason) implements Step {}
    }

    private final Map<String, Inline> inlines = new HashMap<>();
    private final Map<String, List<WordValues>> parts = new HashMap<>();

    private WordValues() {}

    /** The part occurrence whose items first take the number of copies past {@code maximumItems}, in document order. */
    static Optional<String> partOverItemLimit(
            List<WordAnalysis.Part> occurrences, TemplateValues values, int maximumItems) {
        long items = 0;
        for (WordAnalysis.Part occurrence : occurrences) {
            items += ((TemplateValue.Part) values.value(occurrence.name()))
                    .items()
                    .size();
            if (items > maximumItems) {
                return Optional.of(occurrence.name());
            }
        }
        return Optional.empty();
    }

    static Prepared prepare(
            List<TemplateField> fields, TemplateValues values, XWPFDocument document, WordLimits limits) {
        WordValues root = new WordValues();
        List<Pending> pending = new ArrayList<>();
        collect(root, fields, values, "", pending);
        Preparer preparer = new Preparer(document, limits);
        List<String> blockValues = new ArrayList<>();
        for (Pending each : pending) {
            switch (preparer.prepare(each)) {
                case Step.Done done -> {
                    each.scope().inlines.put(each.field(), done.inline());
                    if (done.inline() instanceof Parsed parsed
                            && parsed.markdown().shape() == MarkdownShape.BLOCK) {
                        blockValues.add(parsed.name());
                    }
                }
                case Step.Failed failed -> {
                    return new Unready(failed.reason(), each.value().name());
                }
            }
        }
        return new Ready(root, blockValues);
    }

    Inline inline(String name) {
        return Objects.requireNonNull(inlines.get(name));
    }

    List<WordValues> part(String name) {
        return Objects.requireNonNull(parts.get(name));
    }

    private static void collect(
            WordValues scope,
            List<? extends TemplateField> fields,
            TemplateValues values,
            String prefix,
            List<Pending> pending) {
        for (TemplateField field : fields) {
            String name = field.name();
            String path = prefix + name;
            switch (values.value(name)) {
                case TemplateValue.Text text ->
                    pending.add(new Pending(scope, name, new NamedValue(path, text.text()), false));
                case TemplateValue.Markdown markdown ->
                    pending.add(new Pending(scope, name, new NamedValue(path, markdown.markdown()), true));
                case TemplateValue.Part part -> {
                    List<WordValues> items = new ArrayList<>(part.items().size());
                    scope.parts.put(name, items);
                    for (int index = 0; index < part.items().size(); index++) {
                        WordValues item = new WordValues();
                        items.add(item);
                        collect(
                                item,
                                ((TemplateField.Part) field).fields(),
                                part.items().get(index),
                                path + "[" + index + "].",
                                pending);
                    }
                }
            }
        }
    }

    private static final class Preparer {
        private final XWPFDocument document;
        private final WordLimits limits;
        private @Nullable MarkdownValues markdownValues;

        Preparer(XWPFDocument document, WordLimits limits) {
            this.document = document;
            this.limits = limits;
        }

        Step prepare(Pending pending) {
            NamedValue named = pending.value();
            if (!WordCharacters.isStorable(named.value())) {
                return new Step.Failed(WordValueRefusal.UNSTORABLE_CHARACTER);
            }
            if (pending.markdown()) {
                return parse(named);
            }
            return named.value().length() > limits.maximumValueCharacters()
                    ? new Step.Failed(WordValueRefusal.VALUE_TOO_LONG)
                    : new Step.Done(new Plain(named.value()));
        }

        private Step parse(NamedValue named) {
            if (markdownValues == null) {
                markdownValues = new MarkdownValues(document, limits);
            }
            return switch (markdownValues.parse(named)) {
                case MarkdownParse.Parsed parsed -> new Step.Done(new Parsed(named.name(), parsed.markdown()));
                case MarkdownParse.Refused refused -> new Step.Failed(refused.reason());
            };
        }
    }
}
