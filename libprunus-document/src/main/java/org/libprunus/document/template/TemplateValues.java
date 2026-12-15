package org.libprunus.document.template;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.libprunus.core.annotation.NotApi;

public final class TemplateValues {
    @NotApi
    public enum RowState {
        VISIBLE,
        HIDDEN
    }

    private static final TemplateValues HIDDEN_ROW = new TemplateValues(Map.of(), RowState.HIDDEN);
    private final Map<String, TemplateValue> values;
    private final RowState rowState;

    private TemplateValues(Map<String, TemplateValue> values, RowState rowState) {
        this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
        this.rowState = rowState;
    }

    @NotApi
    public static TemplateValues hiddenRow() {
        return HIDDEN_ROW;
    }

    @NotApi
    public RowState rowState() {
        return rowState;
    }

    public static Builder builder() {
        return new Builder();
    }

    @NotApi
    public TemplateValue value(String name) {
        TemplateValue value = values.get(name);
        if (value == null) throw new IllegalArgumentException("No value for template field: " + name);
        return value;
    }

    @NotApi
    public Map<String, TemplateValue> values() {
        return values;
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

        public Builder condition(TemplateContract.Condition condition, boolean selected, TemplateValues scope) {
            return part(condition.marker(), selected ? List.of(scope) : List.of());
        }

        public Builder textList(String name, List<String> items) {
            return put(name, ScalarListExpansion.text(items));
        }

        public Builder markdownList(String name, List<String> items) {
            return put(name, ScalarListExpansion.markdown(items));
        }

        public TemplateValues build() {
            return new TemplateValues(values, RowState.VISIBLE);
        }

        @NotApi
        public Builder put(String name, TemplateValue value) {
            Objects.requireNonNull(name);
            if (values.putIfAbsent(name, Objects.requireNonNull(value)) != null) {
                throw new IllegalArgumentException("A template field is given twice: " + name);
            }
            return this;
        }
    }
}
