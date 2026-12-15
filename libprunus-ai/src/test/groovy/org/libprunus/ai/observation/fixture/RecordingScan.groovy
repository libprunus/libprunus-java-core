package org.libprunus.ai.observation.fixture

import org.libprunus.ai.observation.PreviewScan
import org.libprunus.ai.observation.PreviewScanBoundary
import org.libprunus.ai.observation.PreviewScanResult

final class RecordingScan implements PreviewScan {

    final List<List<?>> checks = []
    int closes
    private final Closure<PreviewScanResult> decide

    RecordingScan(Closure<PreviewScanResult> decide) {
        this.decide = decide
    }

    @Override
    PreviewScanResult check(String text, PreviewScanBoundary boundary) {
        checks << [text, boundary]
        decide.call(text, boundary)
    }

    @Override
    void close() {
        closes++
    }
}
