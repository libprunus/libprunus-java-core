package org.libprunus.document.template;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class TemplateValues {
    /**
     * Values that do not match the template's fields.
     *
     * @param reason what is wrong
     * @param value the display path of the offending value, {@code name} or {@code part[index].field}
     */
    public record Mismatch(TemplateValueMismatch reason, String value) {}

    private final Map<String, TemplateValue> values;

    private TemplateValues(Map<String, TemplateValue> values) {
        this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    public static Builder builder() {
        return new Builder();
    }

    public TemplateValue value(String name) {
        TemplateValue value = values.get(name);
        if (value == null) throw new IllegalArgumentException("No value for template field: " + name);
        return value;
    }

    /**
     * Finds the first value that does not match the fields. Declared fields are checked first, in declaration order
     * and for a part in item order; values no field declares are reported only when every declared field matches,
     * the first in the order they were given.
     *
     * @param fields the declared fields
     * @return the first mismatch, or empty when every value matches
     */
    public Optional<Mismatch> mismatchAgainst(List<TemplateField> fields) {
        Optional<Mismatch> declared = declaredMismatch(fields, "");
        return declared.isPresent() ? declared : undeclaredMismatch(fields, "");
    }

    private Optional<Mismatch> declaredMismatch(List<? extends TemplateField> fields, String prefix) {
        for (TemplateField field : fields) {
            Optional<Mismatch> mismatch = fieldMismatch(field, prefix);
            if (mismatch.isPresent()) {
                return mismatch;
            }
        }
        return Optional.empty();
    }

    private Optional<Mismatch> undeclaredMismatch(List<? extends TemplateField> fields, String prefix) {
        Set<String> declared = new HashSet<>(fields.size());
        fields.forEach(field -> declared.add(field.name()));
        for (String name : values.keySet()) {
            if (!declared.contains(name)) {
                return mismatch(TemplateValueMismatch.UNDECLARED_VALUE, prefix + name);
            }
        }
        for (TemplateField field : fields) {
            if (field instanceof TemplateField.Part part) {
                Optional<Mismatch> inItems = itemsUndeclaredMismatch(part, prefix + part.name());
                if (inItems.isPresent()) {
                    return inItems;
                }
            }
        }
        return Optional.empty();
    }

    private Optional<Mismatch> itemsUndeclaredMismatch(TemplateField.Part part, String path) {
        List<TemplateValues> items = ((TemplateValue.Part) value(part.name())).items();
        for (int index = 0; index < items.size(); index++) {
            Optional<Mismatch> mismatch = items.get(index).undeclaredMismatch(part.fields(), path + "[" + index + "].");
            if (mismatch.isPresent()) {
                return mismatch;
            }
        }
        return Optional.empty();
    }

    private Optional<Mismatch> fieldMismatch(TemplateField field, String prefix) {
        String path = prefix + field.name();
        TemplateValue value = values.get(field.name());
        if (value == null) {
            return mismatch(TemplateValueMismatch.MISSING_VALUE, path);
        }
        return switch (field) {
            case TemplateField.Text _ ->
                value instanceof TemplateValue.Text || value instanceof TemplateValue.Markdown
                        ? Optional.empty()
                        : mismatch(TemplateValueMismatch.WRONG_KIND, path);
            case TemplateField.Part part ->
                value instanceof TemplateValue.Part partValue
                        ? itemsDeclaredMismatch(part, partValue, path)
                        : mismatch(TemplateValueMismatch.WRONG_KIND, path);
        };
    }

    private static Optional<Mismatch> itemsDeclaredMismatch(
            TemplateField.Part part, TemplateValue.Part value, String path) {
        for (int index = 0; index < value.items().size(); index++) {
            Optional<Mismatch> mismatch =
                    value.items().get(index).declaredMismatch(part.fields(), path + "[" + index + "].");
            if (mismatch.isPresent()) {
                return mismatch;
            }
        }
        return Optional.empty();
    }

    private static Optional<Mismatch> mismatch(TemplateValueMismatch reason, String value) {
        return Optional.of(new Mismatch(reason, value));
    }

    public static final class Builder {
        private final Map<String, TemplateValue> values = new LinkedHashMap<>();

        private Builder() {}

        public Builder text(String name, String text) {
            return put(name, new TemplateValue.Text(text));
        }

        public Builder markdown(String name, String markdown) {
            return put(name, new TemplateValue.Markdown(markdown));
        }

        public Builder part(String name, List<TemplateValues> items) {
            return put(name, new TemplateValue.Part(items));
        }

        public TemplateValues build() {
            return new TemplateValues(values);
        }

        private Builder put(String name, TemplateValue value) {
            Objects.requireNonNull(name);
            if (values.putIfAbsent(name, value) != null) {
                throw new IllegalArgumentException("A template field is given twice: " + name);
            }
            return this;
        }
    }
}
