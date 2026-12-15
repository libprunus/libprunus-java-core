package org.libprunus.core.bytes.fixture

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory

final class AllocationProbe {

    private static final int PROBE_ALLOCATION_SIZE = 1_048_576

    private AllocationProbe() {}

    static long allocatedBytes() {
        (ManagementFactory.threadMXBean as ThreadMXBean).currentThreadAllocatedBytes
    }

    static boolean allocationProbeIsLive() {
        long before = allocatedBytes()
        byte[] probe = new byte[PROBE_ALLOCATION_SIZE]
        before >= 0 && allocatedBytes() - before >= PROBE_ALLOCATION_SIZE && probe.length == PROBE_ALLOCATION_SIZE
    }
}
