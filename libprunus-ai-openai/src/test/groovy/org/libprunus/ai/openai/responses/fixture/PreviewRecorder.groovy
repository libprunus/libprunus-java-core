package org.libprunus.ai.openai.responses.fixture

import static java.util.concurrent.TimeUnit.NANOSECONDS

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import org.libprunus.ai.client.PreviewOptions
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.observation.PreviewObservation
import org.libprunus.ai.observation.PreviewObserver
import org.libprunus.ai.observation.PreviewScan
import org.libprunus.ai.observation.PreviewScanBoundary
import org.libprunus.ai.observation.PreviewScanResult
import org.libprunus.ai.observation.PreviewScanner

final class PreviewRecorder implements PreviewObserver {
    enum Scan { RELEASE_ALL, HOLD_LAST_CHARACTER, STOP_AT_KITE }

    private final List<PreviewObservation> observations = new CopyOnWriteArrayList<>()
    private final CountDownLatch terminal = new CountDownLatch(1)
    private final CountDownLatch released = new CountDownLatch(1)
    private final ObserverBehavior behavior

    PreviewRecorder(ObserverBehavior behavior = ObserverBehavior.STAYS) {
        this.behavior = behavior
    }

    PreviewOptions options(Scan scan = Scan.RELEASE_ALL) {
        PreviewOptions.builder(this).scanner({ new RecordingScan(scan) } as PreviewScanner).build()
    }

    @Override
    void receive(PreviewObservation observation) {
        observations.add(observation)
        if (observation instanceof PreviewObservation.Released) {
            released.countDown()
            switch (behavior) {
                case ObserverBehavior.LEAVES_ON_FIRST_OBSERVATION -> { throw new IllegalStateException('The observer left') }
                case ObserverBehavior.STAYS -> { }
            }
        } else {
            terminal.countDown()
        }
    }

    List<PreviewObservation> awaitTerminal() {
        await(terminal, 'the preview terminal observation')
        List.copyOf(observations)
    }

    void awaitRelease() {
        await(released, 'the first released preview text')
    }

    String releasedText() {
        observations.findAll { it instanceof PreviewObservation.Released }*.text().join()
    }

    private static void await(CountDownLatch latch, String event) {
        if (!latch.await(ClientWindow.WAIT.toNanos(), NANOSECONDS)) {
            throw new AssertionError('Wait budget exhausted for ' + event)
        }
    }

    private static final class RecordingScan implements PreviewScan {
        private final Scan scan
        private int held

        RecordingScan(Scan scan) {
            this.scan = scan
        }

        PreviewScanResult check(String newSuffix, PreviewScanBoundary boundary) {
            held += newSuffix.length()
            if (scan == Scan.STOP_AT_KITE && newSuffix.contains('kite')) {
                return new PreviewScanResult.Stop()
            }
            int keep = scan == Scan.HOLD_LAST_CHARACTER && boundary == PreviewScanBoundary.INCREMENT && held > 0 ? 1 : 0
            int release = held - keep
            held = keep
            new PreviewScanResult.Release(release)
        }

        void close() {}
    }
}
