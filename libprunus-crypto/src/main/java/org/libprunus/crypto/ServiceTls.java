package org.libprunus.crypto;

public final class ServiceTls {
    private ServiceTls() {}

    public static String protocol() {
        return "TLSv1.3";
    }

    public static String namedGroup() {
        return "SecP384r1MLKEM1024";
    }
}
