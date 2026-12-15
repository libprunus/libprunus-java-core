module org.libprunus.json {
    requires static transitive org.jspecify;
    requires transitive org.libprunus.core;
    requires tools.jackson.core;

    exports org.libprunus.json.type.schema;
    exports org.libprunus.json.type;
    exports org.libprunus.json;
}
