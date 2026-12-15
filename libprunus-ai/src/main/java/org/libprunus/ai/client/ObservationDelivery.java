package org.libprunus.ai.client;

import java.util.ArrayDeque;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.construction.Validation;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.observation.SearchObserver;
import org.libprunus.ai.outcome.SearchObservation;
import org.libprunus.core.text.Utf8;

/** Serial callback workers keep application observers off the response reader. */
final class ObservationDelivery {
    private final ExecutorService workers;
    private final Semaphore previewCapacity;
    private final Semaphore searchCapacity;

    public ObservationDelivery(ExecutorService workers, int maximumExchanges) {
        Validation.OBSERVATION.requirePositive(maximumExchanges, "observer capacity");
        this.workers = workers;
        previewCapacity = new Semaphore(maximumExchanges);
        searchCapacity = new Semaphore(maximumExchanges);
    }

    public Session open(Optional<PreviewOptions> preview, Optional<SearchObserver> search, ReceptionLimits limits) {
        Optional<Outlet<String>> text = preview.flatMap(options -> start(previewCapacity, limits, () -> {
            var processor = PreviewProcessor.open(options, limits.observationBytes());
            return new Listener<String>() {
                public void accept(String value) {
                    processor.accept(value);
                }

                public void finish(boolean complete) {
                    if (complete) {
                        processor.end();
                    } else {
                        processor.close();
                    }
                }
            };
        }));
        Optional<Outlet<SearchObservation>> facts =
                search.flatMap(observer -> start(searchCapacity, limits, () -> new Listener<SearchObservation>() {
                    public void accept(SearchObservation value) {
                        observer.receive(value);
                    }

                    public void finish(boolean complete) {}
                }));
        return new Session(text, facts);
    }

    private <T> Optional<Outlet<T>> start(Semaphore capacity, ReceptionLimits limits, Supplier<Listener<T>> listener) {
        if (!capacity.tryAcquire()) {
            Validation.OBSERVATION.logRefusal(RefusalRule.CAPACITY, "observation outlet");
            return Optional.empty();
        }
        var outlet = new Outlet<T>(limits);
        try {
            workers.execute(() -> {
                try {
                    outlet.deliver(listener.get());
                } finally {
                    outlet.abort();
                    capacity.release();
                }
            });
            return Optional.of(outlet);
        } catch (RejectedExecutionException closed) {
            capacity.release();
            return Optional.empty();
        }
    }

    public static final class Session implements AutoCloseable {
        private final Optional<Outlet<String>> text;
        private final Optional<Outlet<SearchObservation>> search;

        private Session(Optional<Outlet<String>> text, Optional<Outlet<SearchObservation>> search) {
            this.text = text;
            this.search = search;
        }

        public Optional<Consumer<String>> text() {
            return text.map(outlet -> value -> {
                if (value.isEmpty()) {
                    return;
                }
                if (Utf8.measureWithin(value, outlet.maximumBytes, new Utf8.Measured())
                        instanceof Utf8.Measured measured) {
                    outlet.offer(value, measured.bytes());
                } else {
                    outlet.abort();
                }
            });
        }

        public Optional<SearchDelivery> search() {
            return search.map(outlet -> outlet::offer);
        }

        /** Stops only the text queue; a later {@link #end()} does not release the discarded tail. */
        public void stopPreview() {
            text.ifPresent(Outlet::abort);
        }

        public void endSearch() {
            search.ifPresent(Outlet::end);
        }

        public void end() {
            text.ifPresent(Outlet::end);
            search.ifPresent(Outlet::end);
        }

        @Override
        public void close() {
            text.ifPresent(Outlet::closeIfOpen);
            search.ifPresent(Outlet::closeIfOpen);
        }
    }

    @FunctionalInterface
    public interface SearchDelivery {
        void receive(SearchObservation observation, int originalBytes);
    }

    private interface Listener<T> {
        void accept(T value);

        void finish(boolean complete);
    }

    private static final class Outlet<T> {
        private enum State {
            OPEN,
            DRAINING,
            ABORTED
        }

        private record Entry<T>(T value, int bytes) {}

        private final ArrayDeque<Entry<T>> queue = new ArrayDeque<>();
        private final int maximumBytes;
        private final int maximumRecords;
        private int bytes;
        private int records;
        private State state = State.OPEN;

        private Outlet(ReceptionLimits limits) {
            maximumBytes = limits.observationBytes();
            maximumRecords = limits.records();
        }

        synchronized void offer(T value, int size) {
            if (state != State.OPEN) {
                return;
            }
            if (size < 1 || records >= maximumRecords || size > maximumBytes - bytes) {
                Validation.OBSERVATION.logRefusal(RefusalRule.LIMIT_EXCEEDED, "observation queue");
                abort();
                return;
            }
            queue.addLast(new Entry<>(value, size));
            bytes += size;
            records++;
            notifyAll();
        }

        synchronized void end() {
            if (state == State.OPEN) {
                state = State.DRAINING;
                notifyAll();
            }
        }

        synchronized void closeIfOpen() {
            if (state == State.OPEN) {
                abort();
            }
        }

        synchronized void abort() {
            state = State.ABORTED;
            queue.clear();
            notifyAll();
        }

        private synchronized @Nullable Entry<T> next() throws InterruptedException {
            while (queue.isEmpty() && state == State.OPEN) {
                wait();
            }
            return queue.pollFirst();
        }

        private synchronized void release(Entry<T> entry) {
            bytes -= entry.bytes;
            records--;
        }

        private synchronized boolean drained() {
            return state == State.DRAINING;
        }

        void deliver(Listener<T> listener) {
            try {
                Entry<T> entry;
                while ((entry = next()) != null) {
                    try {
                        listener.accept(entry.value);
                    } finally {
                        release(entry);
                    }
                }
            } catch (RuntimeException failed) {
                abort();
                Validation.OBSERVATION.logRefusal(RefusalRule.RELEASE_DELIVERY_FAILED, "observation outlet");
            } catch (InterruptedException stopped) {
                abort();
                Thread.currentThread().interrupt();
            } finally {
                listener.finish(drained());
            }
        }
    }
}
