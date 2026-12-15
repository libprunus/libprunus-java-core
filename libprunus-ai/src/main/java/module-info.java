module org.libprunus.ai {
    requires static transitive org.jspecify;
    requires transitive org.libprunus.core;
    requires transitive org.libprunus.json;

    exports org.libprunus.ai.admission;
    exports org.libprunus.ai.batch;
    exports org.libprunus.ai.cache;
    exports org.libprunus.ai.catalog;
    exports org.libprunus.ai.client;
    exports org.libprunus.ai.clock;
    exports org.libprunus.ai.construction;
    exports org.libprunus.ai.cost;
    exports org.libprunus.ai.credential;
    exports org.libprunus.ai.identity;
    exports org.libprunus.ai.logging;
    exports org.libprunus.ai.observation;
    exports org.libprunus.ai.outcome;
    exports org.libprunus.ai.protocol;
    exports org.libprunus.ai.reasoning;
    exports org.libprunus.ai.request;
    exports org.libprunus.ai.routing;
    exports org.libprunus.ai.schema;
    exports org.libprunus.ai.search;
    exports org.libprunus.ai.usage;
    exports org.libprunus.ai.wire;

    uses org.libprunus.ai.protocol.ProtocolTransportFactory;
}
