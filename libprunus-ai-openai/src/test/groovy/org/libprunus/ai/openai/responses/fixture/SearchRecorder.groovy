package org.libprunus.ai.openai.responses.fixture

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.observation.SearchObserver
import org.libprunus.ai.outcome.SearchObservation

final class SearchRecorder implements SearchObserver {
    private final LinkedBlockingQueue<SearchObservation> queue = new LinkedBlockingQueue<>()
    private final ObserverBehavior behavior

    SearchRecorder(ObserverBehavior behavior = ObserverBehavior.STAYS) {
        this.behavior = behavior
    }

    @Override
    void receive(SearchObservation observation) {
        queue.add(observation)
        switch (behavior) {
            case ObserverBehavior.LEAVES_ON_FIRST_OBSERVATION -> { throw new IllegalStateException('The observer left') }
            case ObserverBehavior.STAYS -> { }
        }
    }

    List<SearchObservation> await(int count) {
        def result = []
        count.times {
            def next = queue.poll(ClientWindow.WAIT.toNanos(), TimeUnit.NANOSECONDS)
            if (next == null) {
                throw new AssertionError("Wait budget exhausted for search observation ${result.size() + 1} of ${count}".toString())
            }
            result.add(next)
        }
        result
    }

    int pending() {
        queue.size()
    }
}
