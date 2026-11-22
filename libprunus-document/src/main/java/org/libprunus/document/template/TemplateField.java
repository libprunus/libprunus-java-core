package org.libprunus.document.template;

import java.util.List;

public sealed interface TemplateField {
    String name();

    record Text(String name) implements TemplateField {}

    /**
     * A repeated part.
     *
     * @param name the part's name
     * @param fields the fields of each item, only {@link Text}, in order of first appearance
     */
    record Part(String name, List<Text> fields) implements TemplateField {
        public Part {
            fields = List.copyOf(fields);
        }
    }
}
