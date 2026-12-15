@SuppressWarnings({"requires-automatic", "requires-transitive-automatic"})
module org.libprunus.flyway {
    requires static transitive org.jspecify;
    requires static transitive flyway.core;
    requires static spring.beans;
    requires static transitive spring.boot;
    requires static transitive spring.boot.autoconfigure;
    requires static transitive spring.boot.flyway;
    requires static spring.context;
    requires static spring.core;
    requires org.slf4j;

    exports org.libprunus.flyway;

    opens org.libprunus.flyway to
            spring.core,
            spring.beans,
            spring.context;
}
