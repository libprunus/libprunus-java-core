package org.libprunus.ai.cache

import static org.libprunus.ai.cache.fixture.CacheTestData.projectedBlock
import static org.libprunus.ai.catalog.fixture.CatalogTestData.cacheProfileBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withPartitionBytes
import static org.libprunus.ai.request.fixture.RequestTestData.callRequestBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.utf8
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate

import org.libprunus.ai.cache.ReusablePrefixDigest.Compatibility
import org.libprunus.ai.cache.ReusablePrefixDigest.VerifiedBinding
import org.libprunus.ai.catalog.CacheBoundary
import org.libprunus.ai.catalog.CacheMechanism
import org.libprunus.ai.catalog.CacheReuseControl
import org.libprunus.ai.identity.*
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.request.CacheIntent
import org.libprunus.ai.routing.CachePartition
import org.libprunus.ai.routing.PhysicalSlot
import org.libprunus.ai.routing.SlotGeneration
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ReusablePrefixDigestSpec extends Specification {
    private static final ProtocolId PROTOCOL = new ProtocolId('fixture-protocol')

    def "pins reusable version and base digests for revision #revision and shared value #value"(String revision, String value, String expectedVersion, String expectedBase) {
        given:
        def prefix = [
            projectedBlock(protocol: PROTOCOL, position: 'instruction', category: 'instruction', role: 'developer', text: 'hello'),
            projectedBlock(protocol: PROTOCOL, position: 'shared', category: 'shared', role: 'user', text: value)
        ]
        def binding = new VerifiedBinding.Unbound()

        when:
        def digest = new ReusablePrefixDigest(scope())
        def version = digest.through(compatibility(revision), CacheBoundary.VERSION, binding, prefix.take(1))
        def base = digest.through(compatibility(revision), CacheBoundary.BASE, binding, prefix)

        then:
        verifyAll {
            hex(version) == expectedVersion
            hex(base) == expectedBase
        }

        where:
        revision | value || expectedVersion | expectedBase
        'r1'            | 'alpha'      || 'cc3e519d81989610c9d9b731319437060f0f5c21c005897c097f90104d2b68dc'   | 'b749069afe391be503c4494dea9a783f3792ca9c51db113fc3f2bba1353aa222'
        'r1'            | 'beta'       || 'cc3e519d81989610c9d9b731319437060f0f5c21c005897c097f90104d2b68dc'   | '63a717bf10f7e0cf00255c7885612e23f61527d35ef5154aaff6d24fc729c0df'
        'r2'            | 'alpha'      || '20967d7ce2a6f66fde949a76e9dec637a7d1c75b77bf201e07b0b357243bc99f'   | '3e66ec6c3cc411ef2dba0b35cadc5fcabbe7363bae79ed60147f3ab21a3aa637'
    }

    def "separates reuse evidence by tenant domain actual backend physical index and unsigned generation"() {
        given:
        def backend = new BackendId('backend-a')
        def alternate = new BackendId('backend-b')
        def slot = slotCandidate(physical: new PhysicalSlot(backend, 7), generation: new SlotGeneration(-1L))
        def nextSlot = slotCandidate(physical: new PhysicalSlot(backend, 8), generation: slot.generation())
        def nextGeneration = slotCandidate(physical: slot.physical(), generation: new SlotGeneration(1L))
        def actual = new VerifiedBinding.Backend(backend)
        def variants = [
            ['tenant-a', 'cache-a', actual],
            ['tenant-b', 'cache-a', actual],
            ['tenant-a', 'cache-b', actual],
            ['tenant-a', 'cache-a', new VerifiedBinding.Backend(alternate)],
            ['tenant-a', 'cache-a', new VerifiedBinding.Slot(slot)],
            ['tenant-a', 'cache-a', new VerifiedBinding.Slot(nextSlot)],
            ['tenant-a', 'cache-a', new VerifiedBinding.Slot(nextGeneration)]
        ]
        def prefix = [projectedBlock(protocol: PROTOCOL, position: 'instruction', category: 'instruction', role: 'developer', text: 'hello')]

        when:
        def compatible = compatibility('r1', CacheMechanism.SLOT_AFFINITY)
        def evidence = variants.collect { tenant, domain, binding ->
            new ReusablePrefixDigest(scope(tenant, domain)).through(compatible, CacheBoundary.VERSION, binding, prefix)
        }

        then:
        verifyAll {
            evidence.every { it.size() == 32 }
            evidence.toSet().size() == variants.size()
            hex(evidence[4]) == '0fe40b44f49d32fede810d70ccbcae5aba1ccde2ba6e95edfb1f686227bd1bde'
        }
    }

    def "pins the reusable history digest for #boundary with associations #ids in order"(
        CacheBoundary boundary, List<String> ids, String expected) {
        given:
        def prefix = [
            projectedBlock(protocol: PROTOCOL, position: 'instruction', category: 'instruction', role: 'developer', text: 'hello'),
            projectedBlock(protocol: PROTOCOL, position: 'tool_result', category: 'tool_result', associations: ids, text: 'Café 🪁')
        ]
        def digest = new ReusablePrefixDigest(scope())

        when:
        def actual = digest.through(compatibility('r1'), boundary, new VerifiedBinding.Unbound(), prefix)

        then:
        hex(actual) == expected

        where:
        boundary                      | ids                  || expected
        CacheBoundary.PRIOR_HISTORY   | ['call-1', 'item-1'] || '0b2c91c3d2875636b016ee9b64400aa1839745a39a4f163f770ed6d7a109a857'
        CacheBoundary.CURRENT_HISTORY | ['call-1', 'item-1'] || 'b0e33b6b972061ebf0ab573920024a2425794b05bf738ef1086649df94d2610f'
        CacheBoundary.CURRENT_HISTORY | ['item-1', 'call-1'] || 'b64d1c62b562f5b1d17d0b29063b169a5f6e64ba4e4a4609c2aa9550a8831196'
    }

    def "pins the cache identity spelling for #arm"(String arm, CacheMechanism mechanism, Operation operation, Delivery delivery, CacheBoundary boundary, String expected) {
        given:
        def prefix = [projectedBlock(protocol: PROTOCOL, position: 'instruction', category: 'instruction', role: 'developer', text: 'hello')]
        def digest = new ReusablePrefixDigest(scope())

        when:
        def actual = digest.through(compatibility('r1', mechanism, operation, delivery), boundary, new VerifiedBinding.Unbound(), prefix)

        then:
        hex(actual) == expected

        where:
        arm | mechanism | operation | delivery | boundary || expected
        'CacheMechanism.DISABLED_EXPLICIT' | CacheMechanism.DISABLED_EXPLICIT | Operation.GENERATE | Delivery.SINGLE | CacheBoundary.VERSION || '474773e47bf289b3969a33392d47070b9bd01a7d912dcff68bab118681ec4b74'
        'CacheMechanism.AUTOMATIC' | CacheMechanism.AUTOMATIC | Operation.GENERATE | Delivery.SINGLE | CacheBoundary.VERSION || '2c6f3173241f79998eef9590f0947a12586005efd79177e6b32311167bc4754b'
        'CacheMechanism.EXPLICIT' | CacheMechanism.EXPLICIT | Operation.GENERATE | Delivery.SINGLE | CacheBoundary.VERSION || 'cc3e519d81989610c9d9b731319437060f0f5c21c005897c097f90104d2b68dc'
        'CacheMechanism.SLOT_AFFINITY' | CacheMechanism.SLOT_AFFINITY | Operation.GENERATE | Delivery.SINGLE | CacheBoundary.VERSION || 'daa3c0a338156532d864ca21744bf53c37291e2b096b74f6ef7e055a4f5f16d1'
        'explicit baseline for the operation variants' | CacheMechanism.EXPLICIT | Operation.GENERATE | Delivery.SINGLE | CacheBoundary.VERSION || 'cc3e519d81989610c9d9b731319437060f0f5c21c005897c097f90104d2b68dc'
        'Operation.EMBED' | CacheMechanism.EXPLICIT | Operation.EMBED | Delivery.SINGLE | CacheBoundary.VERSION || 'eee3cf78a2b33f8b4a6699ce51cadb07fb422601e49e14c420e8ae1aa0cc49e3'
        'Operation.RERANK' | CacheMechanism.EXPLICIT | Operation.RERANK | Delivery.SINGLE | CacheBoundary.VERSION || '8c69b88412a3eba721405f5e63bb622148b100ea5cd0e320f03f95a1237919c4'
        'explicit baseline for the delivery variants' | CacheMechanism.EXPLICIT | Operation.GENERATE | Delivery.SINGLE | CacheBoundary.VERSION || 'cc3e519d81989610c9d9b731319437060f0f5c21c005897c097f90104d2b68dc'
        'Delivery.STREAM' | CacheMechanism.EXPLICIT | Operation.GENERATE | Delivery.STREAM | CacheBoundary.VERSION || '21afc93a0ea0423b550bdce6d374b07a782fd754bb409f1713f328ea83dd2ebf'
        'Delivery.BATCH' | CacheMechanism.EXPLICIT | Operation.GENERATE | Delivery.BATCH | CacheBoundary.VERSION || 'd229a4175caa8c254c6e3974603d8baa62c02edb89c51493e12b0e142b2a6603'
        'explicit baseline for the boundary variants' | CacheMechanism.EXPLICIT | Operation.GENERATE | Delivery.SINGLE | CacheBoundary.VERSION || 'cc3e519d81989610c9d9b731319437060f0f5c21c005897c097f90104d2b68dc'
        'CacheBoundary.BASE' | CacheMechanism.EXPLICIT | Operation.GENERATE | Delivery.SINGLE | CacheBoundary.BASE || '338fa32165f0b2b5dc9b4756d8eb99f3747579590490a0229537d2c678585032'
        'CacheBoundary.PRIOR_HISTORY' | CacheMechanism.EXPLICIT | Operation.GENERATE | Delivery.SINGLE | CacheBoundary.PRIOR_HISTORY || '7174177326f9160dc7f3edd909c24cc16ddfad9204ae55a16b2ceceaa0192aa1'
        'CacheBoundary.CURRENT_HISTORY' | CacheMechanism.EXPLICIT | Operation.GENERATE | Delivery.SINGLE | CacheBoundary.CURRENT_HISTORY || 'f4d1b43cf0418484691f2de25d8d1a5b8c20ce25fd2f276aa2fe8ee647a5f7b6'
    }

    def "cache compatibility spends an incomplete builder after reporting its missing model"() {
        given:
        def builder = ReusablePrefixDigest.Compatibility.builder()
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def missing = thrown(IllegalArgumentException)
        missing.message == 'Model identity is required'

        when:
        builder.build()

        then:
        def spent = thrown(IllegalStateException)
        spent.message == 'The builder has already been used'
        log.assertEvents([[RefusalRule.REQUIRED.label(), 'model identity'],
            [RefusalRule.BUILDER_LIFECYCLE.label(), 'cache compatibility']])

        cleanup:
        log?.close()
    }

    def "refuses reusable digest construction when the host omits its cache partition"() {
        given:
        def scope = CacheScope.of(Optional.empty(), new CacheDomain('cache-a'))
        def log = new RefusalLogCapture()

        when:
        new ReusablePrefixDigest(scope)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Cache partition is required for reuse'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'cache partition')

        cleanup:
        log?.close()
    }

    def "accepts a reuse request with the partition supplied by the host"() {
        given:
        def partition = CachePartition.of(utf8('request-scope'))
        def enabled = callRequestBuilder().cache(CacheIntent.REUSE).partition(partition)

        when:
        def accepted = enabled.build()

        then:
        accepted.partition().orElseThrow() == partition
        accepted.cache() == CacheIntent.REUSE
    }

    def "refuses a reuse request without a partition"() {
        given:
        def missing = callRequestBuilder().cache(CacheIntent.REUSE)
        def log = new RefusalLogCapture()

        when:
        missing.build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Cache partition is required for reuse'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'cache partition')

        cleanup:
        log?.close()
    }

    def "keeps supplied partition bytes out of text and the byte-limit refusal"() {
        given:
        def probe = 'partition-scope-proof'
        def bytes = utf8(probe)
        def partition = CachePartition.of(bytes)
        def encodedProbe = HexFormat.of().formatHex(bytes.toArray())
        def limits = withPartitionBytes(bytes.size() - 1)
        def log = new RefusalLogCapture()

        when:
        CachePartition.of(bytes, limits)

        then:
        def failure = thrown(IllegalArgumentException)
        partition.toString() == 'CachePartition'
        failure.message == 'Cache partition exceeds the byte limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'cache partition', probe, encodedProbe)

        cleanup:
        log?.close()
    }

    def "refuses a supplied empty partition"() {
        given:
        def log = new RefusalLogCapture()

        when:
        CachePartition.of(utf8(''))

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Cache partition must be nonempty'
        log.assertRefusal(RefusalRule.NONEMPTY.label(), 'cache partition')

        cleanup:
        log?.close()
    }

    private static CacheScope scope(String tenant = 'tenant-a', String domain = 'cache-a') {
        CacheScope.of(Optional.of(CachePartition.of(utf8(tenant))), new CacheDomain(domain))
    }

    private static Compatibility compatibility(String revision, CacheMechanism mechanism = CacheMechanism.EXPLICIT,
                                               Operation operation = Operation.GENERATE, Delivery delivery = Delivery.SINGLE) {
        def identity = new ModelIdentity(new ModelKey('fixture-model'), new ModelRevision(revision), new DescriptorId('fixture-descriptor'))
        def controls = switch (mechanism) {
            case CacheMechanism.DISABLED_EXPLICIT -> Set.of()
            case CacheMechanism.AUTOMATIC -> Set.of(CacheReuseControl.AUTOMATIC)
            case CacheMechanism.EXPLICIT -> Set.of(CacheReuseControl.EXPLICIT_MARKER)
            case CacheMechanism.SLOT_AFFINITY -> Set.of(CacheReuseControl.SLOT_AFFINITY)
        }
        def profile = cacheProfileBuilder(mechanism == CacheMechanism.DISABLED_EXPLICIT, 'cache-a')
            .mechanism(mechanism).reuseControls(controls).build()
        Compatibility.builder().model(identity).semantics(Bytes.copyOf(new byte[32])).protocol(PROTOCOL)
            .processing(new ProcessingId('standard')).cache(profile).operation(operation).delivery(delivery).build()
    }

    private static String hex(Bytes value) {
        HexFormat.of().formatHex(value.toArray())
    }
}
