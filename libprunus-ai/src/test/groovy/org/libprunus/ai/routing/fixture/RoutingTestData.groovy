package org.libprunus.ai.routing.fixture

import static org.libprunus.ai.identity.fixture.IdentityTestData.destination

import java.net.InetSocketAddress
import java.net.URI
import java.time.Duration
import java.time.Instant
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.identity.BackendId
import org.libprunus.ai.identity.CacheDomain
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.InstanceId
import org.libprunus.ai.identity.QuotaDomain
import org.libprunus.ai.identity.SendDomain
import org.libprunus.ai.routing.CacheIsolation
import org.libprunus.ai.routing.EndpointAuthentication
import org.libprunus.ai.routing.EndpointRegistration
import org.libprunus.ai.routing.FirstWriteFact
import org.libprunus.ai.routing.PhysicalSlot
import org.libprunus.ai.routing.ProxyTarget
import org.libprunus.ai.routing.SlotCandidate
import org.libprunus.ai.routing.SlotGeneration
import org.libprunus.ai.routing.SlotMode
import org.libprunus.ai.routing.SlotRegistration
import org.libprunus.ai.routing.SlotTopology
import org.libprunus.core.bytes.Bytes
import org.libprunus.core.bytes.BytesBuilder

final class RoutingTestData {
    static final URI DEFAULT_ORIGIN = URI.create('https://example.org')
    static final String DEFAULT_PROXY_HOST = 'example.invalid'
    static final Duration HARD_TASK_BOUND = Duration.ofSeconds(2)

    static Bytes singleByteEvidence(byte content) {
        bytes([content] as byte[])
    }

    static Bytes bytes(byte[] contents) {
        bytes(contents, contents.length)
    }

    static Bytes bytes(byte[] contents, int capacityHint) {
        def builder = BytesBuilder.withCapacityHint(capacityHint)
        builder.append(contents, 0, contents.length)
        builder.seal()
    }

    static EndpointRegistration endpoint(Map overrides = [:]) {
        endpointBuilder(overrides).build()
    }

    static EndpointRegistration.Builder endpointBuilder(Map overrides = [:], Set<String> omitted = Set.of(),
                                                         EndpointRegistration.Builder builder = EndpointRegistration.builder()) {
        def defaults = [
            destination: destination(),
            origin: DEFAULT_ORIGIN,
            region: 'paper-kite-region',
            sendDomain: new SendDomain('paper-kite-send'),
            quotaDomain: new QuotaDomain('paper-kite-quota'),
            cacheDomain: new CacheDomain('paper-kite-cache'),
            isolation: CacheIsolation.SHARED,
            connectTimeout: Duration.ofSeconds(1)
        ]
        if (!overrides.containsKey('authentication') && !overrides.containsKey('credentialSource')) {
            defaults.authentication = EndpointAuthentication.none()
        }
        populate(builder, defaults + overrides, omitted)
    }

    static InetSocketAddress proxyAddress(String host = DEFAULT_PROXY_HOST, int port = 8443) {
        InetSocketAddress.createUnresolved(host, port)
    }

    static ProxyTarget proxyTarget(InetSocketAddress address = proxyAddress()) {
        new ProxyTarget(address)
    }

    static FirstWriteFact firstWriteFact(Map overrides = [:]) {
        def values = [
            exchange: new ExchangeId('paper-kite-exchange'),
            destination: destination(),
            observedAt: Instant.EPOCH
        ] + overrides
        new FirstWriteFact(values.exchange, values.destination, values.observedAt)
    }

    static SlotCandidate slotCandidate(Map overrides = [:]) {
        def values = [
            instance: new InstanceId('paper-kite-instance'),
            physical: new PhysicalSlot(new BackendId('paper-kite-backend'), 1),
            generation: new SlotGeneration(1L)
        ] + overrides
        new SlotCandidate(values.instance, values.physical, values.generation)
    }

    static SlotRegistration.ExclusiveLimit exclusiveLimit(Map overrides = [:]) {
        def values = [
            hardTaskBound: HARD_TASK_BOUND,
            maximumPredictedTokens: 8,
            serverTaskLimit: HARD_TASK_BOUND,
            evidence: singleByteEvidence((byte) 0x45)
        ] + overrides
        new SlotRegistration.ExclusiveLimit(
            values.hardTaskBound, values.maximumPredictedTokens, values.serverTaskLimit, values.evidence
        )
    }

    static SlotRegistration.Builder slotRegistrationBuilder(Map overrides = [:], Set<String> omitted = Set.of(),
                                                            ConstructionEntryPoint entry = ConstructionEntryPoint.DEFAULT,
                                                 ConstructionBounds bounds = ConstructionBounds.PROFILE) {
        def candidate = slotCandidate()
        populate(entry.invoke({ SlotRegistration.builder() }, { SlotRegistration.builder(bounds) }), [
            candidates: Set.of(candidate),
            exclusiveLimits: [(candidate.physical()): exclusiveLimit()]
        ] + overrides, omitted)
    }

    static SlotRegistration slotRegistration(Map overrides = [:]) {
        slotRegistrationBuilder(overrides).build()
    }

    static SlotRegistration registeredSlots(Collection<SlotCandidate> candidates) {
        def limits = candidates.collectEntries { candidate ->
            [(candidate.physical()): exclusiveLimit()]
        }
        slotRegistration([candidates: new LinkedHashSet<>(candidates), exclusiveLimits: limits])
    }

    static SlotTopology.Builder topologyBuilder(Map overrides = [:], Set<String> omitted = Set.of(),
                                                ConstructionEntryPoint entry = ConstructionEntryPoint.DEFAULT,
                                                 ConstructionBounds bounds = ConstructionBounds.PROFILE) {
        def candidate = slotCandidate()
        populate(entry.invoke({ SlotTopology.builder() }, { SlotTopology.builder(bounds) }), [
            registration: registeredSlots([candidate]), mode: SlotMode.EXCLUSIVE, candidates: [candidate]
        ] + overrides, omitted)
    }

    static SlotTopology topologyFor(SlotRegistration registration, List<SlotCandidate> candidates) {
        topologyBuilder([registration: registration, candidates: candidates]).build()
    }

    static def populate(builder, Map values, Set<String> omitted = Set.of()) {
        values.each { field, value ->
            if (!omitted.contains(field)) {
                builder."$field"(value)
            }
        }
        builder
    }
    static Set<SlotCandidate> slotCandidates(int count) {
        (0..<count).collect { number -> candidateAt(number) } as LinkedHashSet
    }

    static SlotCandidate candidateAt(int number) {
        def backend = slotCandidate().physical().backend()
        slotCandidate(physical: new PhysicalSlot(backend, number))
    }

}
