package org.libprunus.ai.batch;

public interface BatchReadAuthority {

    BatchAcceptanceReading recordAccepted(BatchAcceptance acceptance);

    BatchAcceptanceReading accepted(BatchAcceptance acceptance);

    BatchReadStart start(BatchRead request);
}
