package org.libprunus.ai.routing;

import java.util.Optional;
import org.libprunus.ai.identity.ExchangeId;

@FunctionalInterface
public interface FirstWriteObservation {

    Optional<FirstWriteWatch> watchFirstWrite(ExchangeId exchange, FirstWriteObserver observer);
}
