module org.libprunus.core {
    requires static transitive org.jspecify;
    requires transitive org.slf4j;

    exports org.libprunus.core.annotation;
    exports org.libprunus.core.bytes;
    exports org.libprunus.core.config;
    exports org.libprunus.core.credential;
    exports org.libprunus.core.decimal;
    exports org.libprunus.core.error;
    exports org.libprunus.core.file;
    exports org.libprunus.core.log.annotation;
    exports org.libprunus.core.log.runtime;
    exports org.libprunus.core.secret;
    exports org.libprunus.core.text;
    exports org.libprunus.core.time;

    uses org.libprunus.core.log.runtime.AbstractLogConfig;
}
