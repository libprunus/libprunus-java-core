package org.libprunus.ai.clock;

public interface CancellationRegistration extends AutoCloseable {

    void close();
}
