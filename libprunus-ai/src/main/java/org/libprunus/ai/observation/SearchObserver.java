package org.libprunus.ai.observation;

import org.libprunus.ai.outcome.SearchObservation;

public interface SearchObserver {
    void receive(SearchObservation observation);
}
