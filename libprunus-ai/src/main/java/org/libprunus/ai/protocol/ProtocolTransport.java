package org.libprunus.ai.protocol;

import java.time.Duration;
import java.util.Optional;
import org.libprunus.core.annotation.NotApi;

@NotApi
public interface ProtocolTransport extends AutoCloseable {

    Optional<TransportSubmission.Ticket> tryReserve(TransportSubmission.OriginalAttempt original);

    @NotApi
    interface Waiting extends ProtocolTransport {
        Optional<TransportSubmission.Ticket> awaitReservation(TransportSubmission.OriginalAttempt original)
                throws InterruptedException;
    }

    TransportExchange submit(TransportSubmission submission);

    void shutdown();

    boolean isTerminated();

    boolean awaitTermination(Duration timeout) throws InterruptedException;

    @Override
    void close();
}
