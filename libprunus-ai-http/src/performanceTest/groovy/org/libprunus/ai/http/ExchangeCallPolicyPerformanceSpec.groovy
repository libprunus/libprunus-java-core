package org.libprunus.ai.http

import static java.nio.charset.StandardCharsets.ISO_8859_1

import java.util.function.Function
import org.apache.hc.core5.http.config.Http1Config
import org.apache.hc.core5.http.impl.nio.SessionInputBufferImpl
import org.apache.hc.core5.http.impl.nio.SessionOutputBufferImpl
import org.libprunus.ai.http.HttpAllocationWorkload.CallHeaders
import org.libprunus.ai.http.HttpAllocationWorkload.HeaderPath
import org.libprunus.ai.http.HttpAllocationWorkload.HeaderShape
import org.libprunus.ai.http.HttpAllocationWorkload.Sample
import org.libprunus.ai.http.HttpAllocationWorkload.SessionBuffers
import spock.lang.Specification

class ExchangeCallPolicyPerformanceSpec extends Specification {
    private static final int BODY_BYTES = 1_024
    private static final int WARMUP_EXCHANGES = 8_192
    private static final int EXCHANGES_PER_SAMPLE = 16_384
    private static final int SAMPLES = 4
    private static final int MAXIMUM_CPU_RATIO = 2
    // Smallest heap object under default object headers.
    private static final int MINIMUM_OBJECT_BYTES = 16

    def "the #shape policy path stays within the CPU ratio and below the cost of one extra heap object per exchange"() {
        given:
        def accessAssembly = { ExchangeSender sender -> sender.@assembly } as Function
        def baseline = new HttpAllocationWorkload(BODY_BYTES, sessionBuffers(), accessAssembly,
            new CallHeaders(shape, HeaderPath.BASELINE))
        def policy = new HttpAllocationWorkload(BODY_BYTES, sessionBuffers(), accessAssembly,
            new CallHeaders(shape, HeaderPath.POLICY))
        baseline.run(WARMUP_EXCHANGES)
        policy.run(WARMUP_EXCHANGES)

        when:
        List<Sample> baselineSamples = []
        List<Sample> policySamples = []
        for (int sample = 0; sample < SAMPLES; sample++) {
            if (sample % 2 == 0) {
                baselineSamples << baseline.sample(EXCHANGES_PER_SAMPLE)
                policySamples << policy.sample(EXCHANGES_PER_SAMPLE)
            } else {
                policySamples << policy.sample(EXCHANGES_PER_SAMPLE)
                baselineSamples << baseline.sample(EXCHANGES_PER_SAMPLE)
            }
        }
        assert baselineSamples.size() == SAMPLES && policySamples.size() == SAMPLES
        long baselineBytes = baselineSamples.collect { it.bytes() }.min()
        long policyBytes = policySamples.collect { it.bytes() }.min()
        long baselineCpu = baselineSamples.collect { it.cpuNanos() }.min()
        long policyCpu = policySamples.collect { it.cpuNanos() }.min()
        println("HTTP policy ${shape} minima per exchange: " +
            "baseline ${baselineBytes.intdiv(EXCHANGES_PER_SAMPLE)} B, ${baselineCpu.intdiv(EXCHANGES_PER_SAMPLE)} ns CPU, " +
            "policy ${policyBytes.intdiv(EXCHANGES_PER_SAMPLE)} B, ${policyCpu.intdiv(EXCHANGES_PER_SAMPLE)} ns CPU")

        then:
        verifyAll {
            baselineBytes > 0L
            baselineCpu > 0L
            policyCpu > 0L
            assert policyCpu < baselineCpu * MAXIMUM_CPU_RATIO :
                "Policy CPU minimum ${policyCpu} ns, baseline CPU minimum ${baselineCpu} ns, ratio limit ${MAXIMUM_CPU_RATIO}"
            assert policyBytes - baselineBytes < MINIMUM_OBJECT_BYTES * EXCHANGES_PER_SAMPLE :
                "Policy minimum ${policyBytes} bytes, baseline minimum ${baselineBytes} bytes, ${EXCHANGES_PER_SAMPLE} exchanges per sample"
        }

        cleanup:
        try {
            policy?.close()
        } finally {
            baseline?.close()
        }

        where:
        shape << HeaderShape.values()
    }

    private static SessionBuffers sessionBuffers() {
        def bufferBytes = HttpResponseConsumer.RECEIVE_CREDIT
        def lineBufferBytes = Math.min(bufferBytes, 512)
        new SessionBuffers(
            new SessionInputBufferImpl(bufferBytes, lineBufferBytes, Http1Config.DEFAULT.maxLineLength, ISO_8859_1),
            new SessionOutputBufferImpl(bufferBytes, lineBufferBytes, ISO_8859_1))
    }
}
