package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.UTF_8

import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import org.apache.hc.core5.http.nio.CapacityChannel
import spock.lang.Specification

class ResponseBodyPauseSpec extends Specification {

    def "a pause that retained nothing reports no buffered bytes and yields no buffer"() {
        given:
        def pause = new ResponseBodyPause()

        when:
        def taken = pause.takeBuffered()

        then:
        verifyAll {
            pause.bufferedBytes() == 0
            taken == null
        }
    }

    def "retained chunks are handed over once in arrival order"() {
        given:
        def pause = new ResponseBodyPause()

        when:
        pause.retain(ByteBuffer.wrap('abc'.getBytes(UTF_8)))
        pause.retain(ByteBuffer.wrap('de'.getBytes(UTF_8)))
        int buffered = pause.bufferedBytes()
        def taken = pause.takeBuffered()
        def content = new byte[taken.remaining()]
        taken.get(content)

        then:
        verifyAll {
            buffered == 5
            new String(content, UTF_8) == 'abcde'
            taken.isReadOnly()
            pause.bufferedBytes() == 0
            pause.takeBuffered() == null
        }
    }

    def "discard drops the retained bytes and the capacity channel but keeps the acquisition"() {
        given:
        def pause = new ResponseBodyPause()
        def acquisition = new CompletableFuture<Void>()
        pause.acquisition = acquisition
        pause.capacity = Stub(CapacityChannel)
        pause.retain(ByteBuffer.wrap('abc'.getBytes(UTF_8)))

        when:
        pause.discard()

        then:
        verifyAll {
            pause.bufferedBytes() == 0
            pause.takeBuffered() == null
            pause.capacity == null
            pause.acquisition.is(acquisition)
            !acquisition.isCancelled()
        }
    }

    def "cancel interrupts a pending acquisition and drops the retained bytes and capacity channel"() {
        given:
        def pause = new ResponseBodyPause()
        def acquisition = new CompletableFuture<Void>()
        pause.acquisition = acquisition
        pause.capacity = Stub(CapacityChannel)
        pause.retain(ByteBuffer.wrap('abc'.getBytes(UTF_8)))

        when:
        pause.cancel()

        then:
        verifyAll {
            acquisition.isCancelled()
            pause.acquisition == null
            pause.capacity == null
            pause.bufferedBytes() == 0
            pause.takeBuffered() == null
        }
    }

    def "cancel without a pending acquisition still drops the retained bytes and capacity channel"() {
        given:
        def pause = new ResponseBodyPause()
        pause.capacity = Stub(CapacityChannel)
        pause.retain(ByteBuffer.wrap('abc'.getBytes(UTF_8)))

        when:
        pause.cancel()

        then:
        verifyAll {
            pause.acquisition == null
            pause.capacity == null
            pause.bufferedBytes() == 0
            pause.takeBuffered() == null
        }
    }
}
