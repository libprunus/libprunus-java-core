package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum SchemaFeature {
    OBJECT("object"),
    CLOSED_PROPERTIES("closed_properties"),
    REQUIRED("required"),
    ITEMS("items"),
    ENUM("enum"),
    CONST("const");

    private final String spelling;

    SchemaFeature(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
