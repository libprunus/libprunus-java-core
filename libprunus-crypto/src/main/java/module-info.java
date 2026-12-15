module org.libprunus.crypto {
    requires static transitive org.jspecify;
    requires transitive org.libprunus.core;
    requires org.bouncycastle.provider;

    exports org.libprunus.crypto.algorithm;
    exports org.libprunus.crypto;
}
