package org.libprunus.ai.request.fixture

import org.libprunus.ai.request.VersionedText

final class ObservedManifestEntries extends AbstractList<VersionedText> {
    private final List<VersionedText> original
    private int reads

    ObservedManifestEntries(List<VersionedText> original) {
        this.original = original
    }

    @Override
    VersionedText get(int index) {
        reads++
        original.get(index)
    }

    @Override
    int size() {
        original.size()
    }

    int elementReads() {
        reads
    }
}
