package org.libprunus.json.fixture

import static org.libprunus.json.fixture.AllocationProbe.allocationOf

final class SnapshotAllocationProbe {

    private static final int WIDE_SNAPSHOT_WIDTH = 4_096

    private SnapshotAllocationProbe() {}

    static <Element> List<Element> wideMutableSource(Element entry) {
        new ArrayList<>(Collections.nCopies(WIDE_SNAPSHOT_WIDTH, entry))
    }

    static long allocationWithExtraCopy(List<?> source) {
        allocationOf { List.copyOf(new ArrayList<>(source)) }
    }
}
