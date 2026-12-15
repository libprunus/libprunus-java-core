package org.libprunus.json.fixture

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.libprunus.json.JsonValue

final class AllocationProbe {

    private static final int PROBE_ALLOCATION_SIZE = 1_048_576
    private static final int WARM_UP_RUNS = 3
    private static final int SAMPLE_RUNS = 5

    record Sample(long allocatedBytes, Object result) {}

    private AllocationProbe() {}

    static long allocatedBytes() {
        (ManagementFactory.threadMXBean as ThreadMXBean).currentThreadAllocatedBytes
    }

    static boolean allocationProbeIsLive() {
        long before = allocatedBytes()
        byte[] probe = new byte[PROBE_ALLOCATION_SIZE]
        before >= 0 && allocatedBytes() - before >= PROBE_ALLOCATION_SIZE && probe.length == PROBE_ALLOCATION_SIZE
    }

    static long allocationOf(Closure<?> work) {
        minimumSample(work).allocatedBytes()
    }

    static long allocationOf(int warmUpRuns, int sampleRuns, Closure<?> work) {
        minimumSample(warmUpRuns, sampleRuns, work).allocatedBytes()
    }

    static Sample minimumSample(Closure<?> work) {
        minimumSample(WARM_UP_RUNS, SAMPLE_RUNS, work)
    }

    static Sample minimumSample(int warmUpRuns, int sampleRuns, Closure<?> work) {
        for (int run = 0; run < warmUpRuns; run++) {
            work.call()
        }
        long minimum = Long.MAX_VALUE
        Object minimumResult = null
        for (int run = 0; run < sampleRuns; run++) {
            long before = allocatedBytes()
            Object result = work.call()
            long allocated = allocatedBytes() - before
            if (allocated < minimum) {
                minimum = allocated
                minimumResult = result
            }
        }
        new Sample(minimum, minimumResult)
    }

    static long netAllocationOf(Closure<?> work, Closure<?> idle) {
        Math.max(0L, allocationOf(work) - allocationOf(idle))
    }

    @groovy.transform.CompileStatic
    static long allocatedByHashCode(JsonValue value) {
        netAllocationOf({ value.hashCode(); null }, { value.getClass(); null })
    }
}
