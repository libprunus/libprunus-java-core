package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.ISO_8859_1

import java.util.function.Function
import org.apache.hc.core5.http.config.CharCodingConfig
import org.apache.hc.core5.http.config.Http1Config
import org.apache.hc.core5.http.impl.nio.ClientHttp1StreamDuplexerFactory
import org.apache.hc.core5.http.protocol.HttpProcessorBuilder
import org.apache.hc.core5.reactor.ProtocolIOSession
import spock.lang.Specification

class HttpTransportAllocationPerformanceSpec extends Specification {
    private static final int SMALL_BODY = 32 * 1024
    private static final int LARGE_BODY = 512 * 1024
    private static final int WARMUP_EXCHANGES = 8_192
    private static final int EXCHANGES_PER_SAMPLE = 16_384
    private static final int SAMPLES = 4

    def "library and Apache allocations stay bounded when fixed original bodies grow against the same bounded receipt"() {
        given:
        def accessAssembly = { ExchangeSender sender -> sender.@assembly } as Function
        def small = new HttpAllocationWorkload(SMALL_BODY, sessionBuffers(), accessAssembly)
        def large = new HttpAllocationWorkload(LARGE_BODY, sessionBuffers(), accessAssembly)
        small.run(WARMUP_EXCHANGES)
        large.run(WARMUP_EXCHANGES)

        when:
        def measurements = (1..SAMPLES).collect {
            [measure(small), measure(large)]
        }
        def minimum = [0, 1].collect { size ->
            [library: measurements.collect { it[size].library }.min(),
                apache: measurements.collect { it[size].apache }.min()]
        }
        def phaseMinima = [0, 1].collect { size ->
            ['librarySend', 'libraryReceive', 'apacheSend', 'apacheReceive'].collectEntries { phase ->
                [(phase): measurements.collect { it[size][phase] }.min()]
            }
        }
        println("HTTP allocation sample minima (bytes per exchange): " +
            "${SMALL_BODY} body bytes ${minimum[0]}, ${LARGE_BODY} body bytes ${minimum[1]}")
        println("HTTP allocation phase minima: ${SMALL_BODY} body bytes ${phaseMinima[0]}, " +
            "${LARGE_BODY} body bytes ${phaseMinima[1]}")

        then:
        verifyAll {
            measurements.size() == SAMPLES
            measurements.every { it.size() == 2 }
            measurements.every { pair -> pair.every { it.library > 0L && it.apache > 0L } }
            minimum[1].library < minimum[0].library + (LARGE_BODY - SMALL_BODY).intdiv(4)
            minimum[1].apache < minimum[0].apache + (LARGE_BODY - SMALL_BODY).intdiv(4)
        }

        cleanup:
        try {
            large?.close()
        } finally {
            small?.close()
        }
    }

    private HttpAllocationWorkload.SessionBuffers sessionBuffers() {
        def bufferBytes = HttpResponseConsumer.RECEIVE_CREDIT
        def config = Http1Config.custom().setBufferSize(bufferBytes).setInitialWindowSize(bufferBytes).build()
        def coding = CharCodingConfig.custom().setCharset(ISO_8859_1).build()
        def duplexer = new ClientHttp1StreamDuplexerFactory(HttpProcessorBuilder.create().build(), config, coding)
            .create(Stub(ProtocolIOSession))
        def superclass = GroovySystem.metaClassRegistry.getMetaClass(duplexer.class.superclass)
        new HttpAllocationWorkload.SessionBuffers(
            superclass.getAttribute(duplexer, 'inbuf'), superclass.getAttribute(duplexer, 'outbuf'))
    }

    private static Map<String, Long> measure(HttpAllocationWorkload workload) {
        workload.run(EXCHANGES_PER_SAMPLE)
        long librarySend = workload.@librarySend
        long libraryReceive = workload.@libraryReceive
        long apacheSend = workload.@apacheSend
        long apacheReceive = workload.@apacheReceive
        [librarySend: librarySend.intdiv(EXCHANGES_PER_SAMPLE),
            libraryReceive: libraryReceive.intdiv(EXCHANGES_PER_SAMPLE),
            apacheSend: apacheSend.intdiv(EXCHANGES_PER_SAMPLE),
            apacheReceive: apacheReceive.intdiv(EXCHANGES_PER_SAMPLE),
            library: (librarySend + libraryReceive).intdiv(EXCHANGES_PER_SAMPLE),
            apache: (apacheSend + apacheReceive).intdiv(EXCHANGES_PER_SAMPLE)]
    }
}
