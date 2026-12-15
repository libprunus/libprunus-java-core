package org.libprunus.ai.client;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.OBSERVATION;

import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.observation.PreviewObservation;
import org.libprunus.ai.observation.PreviewObserver;
import org.libprunus.ai.observation.PreviewScan;
import org.libprunus.ai.observation.PreviewScanBoundary;
import org.libprunus.ai.observation.PreviewScanResult;
import org.libprunus.ai.observation.PreviewScanner;
import org.libprunus.core.text.Utf8;

final class PreviewProcessor implements AutoCloseable {

    private enum State {
        OPEN,
        CLOSED
    }

    private final PreviewObserver observer;
    private final int observationBytes;
    private final Utf8.Measured measurement = new Utf8.Measured();
    private @Nullable PreviewScan scan;
    private @Nullable StringBuilder unreleased;
    private int unreleasedBytes;
    private int releasedCharacters;
    private long sequence;
    private State state = State.OPEN;

    private PreviewProcessor(PreviewObserver observer, int observationBytes) {
        this.observer = observer;
        this.observationBytes = observationBytes;
    }

    static PreviewProcessor open(PreviewOptions options, int observationBytes) {
        OBSERVATION.requireNonnegative(observationBytes, "preview byte limit");
        BuilderLifecycle.require(options, "preview options", OBSERVATION, PLURAL);
        PreviewProcessor processor = new PreviewProcessor(options.observer(), observationBytes);
        PreviewScanner scanner = options.scanner();
        if (scanner == null) {
            OBSERVATION.logRefusal(RefusalRule.NOT_CONFIGURED, "scanner missing");
            processor.finish(new PreviewObservation.ScanStopped());
            return processor;
        }
        try {
            processor.scan = Objects.requireNonNull(scanner.open());
        } catch (RuntimeException failure) {
            OBSERVATION.logRefusal(RefusalRule.FAILED, "scanner open");
            processor.finish(new PreviewObservation.Interrupted());
        }
        return processor;
    }

    void accept(String text) {
        if (state == State.CLOSED || text.isEmpty()) {
            return;
        }
        switch (Utf8.measureWithin(text, observationBytes - unreleasedBytes, measurement)) {
            case Utf8.Measured measured -> unreleasedBytes += measured.bytes();
            case Utf8.Refused refusal -> {
                OBSERVATION.logRefusal(RefusalRule.fromUtf8(refusal), "preview text");
                finish(new PreviewObservation.Interrupted());
                return;
            }
        }
        StringBuilder pending = unreleased;
        if (pending != null) {
            if (text.length() > Integer.MAX_VALUE - pending.length()) {
                compact(pending);
            }
            pending.append(text);
        }
        check(text, PreviewScanBoundary.INCREMENT);
    }

    void end() {
        if (state == State.CLOSED) {
            return;
        }
        check("", PreviewScanBoundary.END);
        if (state == State.OPEN) {
            finish(new PreviewObservation.Ended());
        }
    }

    @Override
    public void close() {
        if (state == State.OPEN) {
            finish(new PreviewObservation.Interrupted());
        }
    }

    private void check(String suffix, PreviewScanBoundary boundary) {
        PreviewScan current = Objects.requireNonNull(scan);
        PreviewScanResult result;
        try {
            result = Objects.requireNonNull(current.scan(suffix, boundary));
        } catch (RuntimeException failure) {
            OBSERVATION.logRefusal(refusalRule(boundary), "scanner check");
            finish(new PreviewObservation.Interrupted());
            return;
        }
        if (state == State.OPEN) {
            switch (result) {
                case PreviewScanResult.Release release -> release(suffix, release.safeCharacters());
                case PreviewScanResult.Stop ignored -> {
                    OBSERVATION.logRefusal(refusalRule(boundary), "scanner stop");
                    finish(new PreviewObservation.ScanStopped());
                }
            }
        }
    }

    private static RefusalRule refusalRule(PreviewScanBoundary boundary) {
        return switch (boundary) {
            case INCREMENT -> RefusalRule.INCREMENT;
            case END -> RefusalRule.END;
        };
    }

    private void release(String suffix, int length) {
        StringBuilder pending = unreleased;
        int pendingLength = pending == null ? suffix.length() : pending.length() - releasedCharacters;
        if (length < 0
                || length > pendingLength
                || length < pendingLength
                        && Character.isLowSurrogate(
                                pending == null
                                        ? suffix.charAt(length)
                                        : pending.charAt(releasedCharacters + length))) {
            OBSERVATION.logRefusal(RefusalRule.INVALID_CHARACTER_BOUNDARY, "scanner release");
            finish(new PreviewObservation.ScanStopped());
            return;
        }
        if (length == 0) {
            if (pending == null && !suffix.isEmpty()) {
                unreleased = new StringBuilder(suffix.length()).append(suffix);
            }
            return;
        }
        String released = pending == null
                ? suffix.substring(0, length)
                : pending.substring(releasedCharacters, releasedCharacters + length);
        if (length == pendingLength) {
            clearPending();
        } else {
            if (!(Utf8.measureWithin(released, unreleasedBytes, measurement) instanceof Utf8.Measured measured)) {
                throw new IllegalStateException("Validated text must fit its UTF-8 allowance");
            }
            unreleasedBytes -= measured.bytes();
            if (pending == null) {
                unreleased = new StringBuilder(pendingLength - length).append(suffix, length, pendingLength);
            } else {
                releasedCharacters += length;
                if (releasedCharacters >= pendingLength - length) {
                    compact(pending);
                }
            }
        }
        try {
            observer.receive(new PreviewObservation.Released(++sequence, released));
        } catch (RuntimeException failure) {
            OBSERVATION.logRefusal(RefusalRule.RELEASE_DELIVERY_FAILED, "preview observer");
            stop();
        }
    }

    private void finish(PreviewObservation terminal) {
        if (state == State.CLOSED) {
            return;
        }
        stop();
        try {
            observer.receive(terminal);
        } catch (RuntimeException failure) {
            OBSERVATION.logRefusal(RefusalRule.TERMINAL_DELIVERY_FAILED, "preview observer");
        }
    }

    private void stop() {
        state = State.CLOSED;
        clearPending();
        PreviewScan current = scan;
        scan = null;
        if (current != null) {
            try {
                current.close();
            } catch (RuntimeException failure) {
                OBSERVATION.logRefusal(RefusalRule.FAILED, "scanner close");
            }
        }
    }

    private void compact(StringBuilder pending) {
        pending.delete(0, releasedCharacters);
        releasedCharacters = 0;
    }

    private void clearPending() {
        unreleased = null;
        unreleasedBytes = 0;
        releasedCharacters = 0;
    }
}
