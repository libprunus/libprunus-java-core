package org.libprunus.buildguard.wiring.fixture;

public final class PublicationConsumer extends PublicationProvider {
    public int binding() {
        super.run();
        return PublicationConsumer.VALUE;
    }
}
