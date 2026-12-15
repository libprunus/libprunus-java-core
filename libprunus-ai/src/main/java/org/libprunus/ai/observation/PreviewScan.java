package org.libprunus.ai.observation;

public interface PreviewScan extends AutoCloseable, PreviewObservation.Scanner {
    /** The session sees each suffix once. Its release length addresses all withheld text, including at END. */
    PreviewScanResult check(String newSuffix, PreviewScanBoundary boundary);

    @Override
    void close();

    @Override
    default PreviewScanResult scan(String suffix, PreviewScanBoundary boundary) {
        return check(suffix, boundary);
    }
}
