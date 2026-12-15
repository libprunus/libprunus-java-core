package org.libprunus.ai.observation;

public sealed interface PreviewScanResult permits PreviewScanResult.Release, PreviewScanResult.Stop {
    /** A prefix of all unreleased text measured in UTF-16 code units on a Unicode scalar boundary. */
    record Release(int safeCharacters) implements PreviewScanResult {}

    record Stop() implements PreviewScanResult {}
}
