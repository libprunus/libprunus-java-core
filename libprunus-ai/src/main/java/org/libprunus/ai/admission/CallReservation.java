package org.libprunus.ai.admission;

public interface CallReservation extends AutoCloseable {

    void finish(ReservationOutcome outcome);

    @Override
    void close();
}
