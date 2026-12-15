package org.libprunus.ai.request

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.callRequestBuilder

import java.time.Instant
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.routing.CachePartition
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class CallRequestSpec extends Specification {
    def "call request preserves #kind with cache intent #intent"() {
        given:
        def builder = callRequestBuilder().cache(intent)
        attachment.apply(builder, partition)

        when:
        def request = builder.build()

        then:
        request.partition() == Optional.ofNullable(partition)
        request.cache() == intent

        where:
        kind                           | intent               | attachment         | partition
        'an absent partition'          | CacheIntent.DISABLED | Attachment.ABSENT  | null
        'a single-byte partition'      | CacheIntent.DISABLED | Attachment.PRESENT | CachePartition.of(Bytes.copyOf([0] as byte[]))
        'a nonempty binary partition'  | CacheIntent.REUSE    | Attachment.PRESENT | CachePartition.of(Bytes.copyOf([0, -1, 0] as byte[]))
    }

    def "building a call request retains disabled caching"() {
        given:
        def builder = callRequestBuilder()

        when:
        def first = builder.build()

        then:
        first.cache() == CacheIntent.DISABLED
    }

    def "retains the exact host deadline when one is supplied"() {
        given:
        def deadline = Instant.EPOCH.plusNanos(1)
        def builder = callRequestBuilder().notAfter(deadline)

        when:
        def request = builder.build()

        then:
        request.notAfter() == Optional.of(deadline)
    }

    def "a missing deadline is refused and preserves the accepted deadline"() {
        given:
        def deadline = Instant.EPOCH.plusNanos(1)
        def builder = callRequestBuilder().notAfter(deadline)
        def log = new RefusalLogCapture()

        when:
        builder.notAfter(null)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Not after is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'not after')
        builder.build().notAfter() == Optional.of(deadline)

        cleanup:
        log?.close()
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(callRequestBuilder())

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }
    private enum Attachment {
        ABSENT, PRESENT

        void apply(CallRequest.Builder builder, CachePartition partition) {
            switch (this) {
                case ABSENT -> { }
                case PRESENT -> builder.partition(partition)
            }
        }
    }
}
