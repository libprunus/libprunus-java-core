@SuppressWarnings({"requires-automatic", "requires-transitive-automatic"})
module org.libprunus.spring {
    requires static transitive org.jspecify;
    requires transitive org.libprunus.core;
    requires static org.libprunus.ai;
    requires static transitive org.apache.commons.logging;
    requires static transitive jakarta.servlet;
    requires static transitive spring.beans;
    requires static transitive spring.boot;
    requires static transitive spring.boot.autoconfigure;
    requires static transitive spring.boot.jackson;
    requires static transitive spring.boot.webmvc;
    requires static transitive spring.context;
    requires static transitive spring.core;
    requires static transitive spring.security.core;
    requires static transitive spring.web;
    requires static transitive spring.webmvc;
    requires static transitive tools.jackson.databind;

    exports org.libprunus.spring.ai;
    exports org.libprunus.spring.config;
    exports org.libprunus.spring.config.json;
    exports org.libprunus.spring.config.required;
    exports org.libprunus.spring.error;

    opens org.libprunus.spring.ai to
            spring.core,
            spring.beans,
            spring.context;
    opens org.libprunus.spring.config to
            spring.core,
            spring.beans,
            spring.context;
    opens org.libprunus.spring.config.json to
            spring.core,
            spring.beans,
            spring.context;
    opens org.libprunus.spring.config.required to
            spring.core,
            spring.beans,
            spring.context;
    opens org.libprunus.spring.error to
            spring.core,
            spring.beans,
            spring.context;
}
