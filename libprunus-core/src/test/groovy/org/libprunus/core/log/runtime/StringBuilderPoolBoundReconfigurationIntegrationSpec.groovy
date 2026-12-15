package org.libprunus.core.log.runtime

import spock.lang.Specification

class StringBuilderPoolBoundReconfigurationIntegrationSpec extends Specification {

    def "a builder whose capacity was admitted under the previous bound is rejected after the global bound is lowered such that the dynamic threshold shrinks below its capacity"() {
        given: "pool a context whose builder fits the initial retention threshold"
        def originalBound = LogRuntime.@boundMaxMessageLength
        LogRuntime.@boundMaxMessageLength = 5000
        StringBuilderPool.@POOL.remove()
        def ctx = StringBuilderPool.acquire()
        ctx.builder.ensureCapacity(9500)
        StringBuilderPool.release(ctx)
        def reacq1 = StringBuilderPool.acquire()

        and: "confirm the precondition: the previously-released ctx is indeed pooled"
        assert reacq1.is(ctx)

        when: "lower the retention threshold below the builder's capacity and release the context again"
        LogRuntime.@boundMaxMessageLength = 1000
        StringBuilderPool.release(reacq1)
        def reacq2 = StringBuilderPool.acquire()

        then: "the pool discards the oversized builder and returns a fresh context"
        !reacq2.is(ctx)

        and: "the new builder has the initial capacity"
        reacq2.builder.capacity() == StringBuilderPool.@INITIAL_CAPACITY

        cleanup:
        StringBuilderPool.release(reacq2)
        StringBuilderPool.@POOL.remove()
        LogRuntime.@boundMaxMessageLength = originalBound
    }
}
