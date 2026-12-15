module org.libprunus.file {
    requires static transitive org.jspecify;
    requires java.desktop;
    requires java.xml;
    requires org.apache.commons.compress;
    requires org.libprunus.core;
    requires tools.jackson.core;

    exports org.libprunus.file;
}
