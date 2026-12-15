package org.libprunus.ai.cache

import static org.libprunus.ai.catalog.fixture.CatalogTestData.NAMING_LIMITS
import static org.libprunus.ai.catalog.fixture.CatalogTestData.entry
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.request.fixture.RequestTestData.offeredTools
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.function.UnaryOperator
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.libprunus.ai.catalog.ModelCatalog
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.CacheDomain
import org.libprunus.ai.routing.CachePartition
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ScopedRouteKeySpec extends Specification {
    private static final byte[] HMAC_KEY = (0..31) as byte[]
    private static final String DOMAIN = 'cache-a'

    def "the key equals an independently framed digest of the selected scope, revision and ordered blocks"() {
        given:
        def description = description()
        def key = scopedKey(description, partition)
        def blocks = [[kind: 'tool', content: 'tool-a'], [kind: 'shared', content: 'shared-a']]

        when:
        def actual = key.optimizationKey(utf8('marker'), blocks.collect { block(it) })

        then:
        actual == expectedKey(description, partition, 'marker', blocks)

        where:
        partition << [null, 'tenant-a']
    }

    def "reordering the blocks changes the key to the digest of the reordered sequence"() {
        given:
        def description = description()
        def key = scopedKey(description, null)
        def first = [kind: 'tool', content: 'tool-a']
        def second = [kind: 'shared', content: 'shared-a']

        when:
        def ordered = key.optimizationKey(utf8(''), [block(first), block(second)])
        def reordered = key.optimizationKey(utf8(''), [block(second), block(first)])

        then:
        verifyAll {
            ordered == expectedKey(description, null, '', [first, second])
            reordered == expectedKey(description, null, '', [second, first])
            ordered != reordered
        }
    }

    def "a caller list that is changed afterwards does not alter a key already derived"() {
        given:
        def description = description()
        def key = scopedKey(description, null)
        def blocks = [block([kind: 'tool', content: 'tool-a'])]
        def before = key.optimizationKey(utf8(''), blocks)

        when:
        blocks.add(block([kind: 'shared', content: 'shared-a']))
        def after = key.optimizationKey(utf8(''), blocks)

        then:
        verifyAll {
            before == expectedKey(description, null, '', [[kind: 'tool', content: 'tool-a']])
            after == expectedKey(description, null, '', [[kind: 'tool', content: 'tool-a'], [kind: 'shared', content: 'shared-a']])
            before != after
        }
    }

    def "a block count up to the item cap derives the digest of exactly those blocks"() {
        given:
        def description = description()
        def key = scopedKey(description, null, [bounds: withItems(2)])
        def blocks = (1..count).collect { [kind: 'shared', content: 'shared-' + it] }

        when:
        def actual = key.optimizationKey(utf8(''), blocks.collect { block(it) })

        then:
        actual == expectedKey(description, null, '', blocks)

        where:
        count << [1, 2]
    }

    def "a block count beyond the item cap is refused before a key is derived"() {
        given:
        def digestCalls = 0
        def counting = { Bytes input -> digestCalls++; hmac().apply(input) } as UnaryOperator
        def key = scopedKey(description(), null, [bounds: withItems(2), keyedDigest: counting])
        def blocks = (1..3).collect { block([kind: 'shared', content: 'shared-' + it]) }

        when:
        key.optimizationKey(utf8(''), blocks)

        then:
        thrown(IllegalArgumentException)
        digestCalls == 0
    }

    def "each supplied block is read exactly once while the key is derived"() {
        given:
        def description = description()
        def key = scopedKey(description, null)
        def blocks = [[kind: 'tool', content: 'tool-a'], [kind: 'shared', content: 'shared-a'], [kind: 'shared', content: 'shared-b']]
        def reads = 0
        def supplied = blocks.collect { block(it) }
        def counting = new AbstractList<ScopedRouteKey.Block>() {
            ScopedRouteKey.Block get(int index) {
                reads++
                supplied[index]
            }

            int size() {
                supplied.size()
            }
        }

        when:
        def actual = key.optimizationKey(utf8(''), counting)

        then:
        verifyAll {
            reads == blocks.size()
            actual == expectedKey(description, null, '', blocks)
        }
    }

    private static ScopedRouteKey scopedKey(description, String partition, Map overrides = [:]) {
        def fields = [bounds: ConstructionBounds.PROFILE, keyedDigest: hmac()] + overrides
        def selected = partition == null ? Optional.empty() : Optional.of(CachePartition.of(utf8(partition)))
        new ScopedRouteKey(new ScopedRouteKey.Binding(new CacheDomain(DOMAIN), selected), description, offeredTools(),
            fields.bounds, fields.keyedDigest)
    }

    private static description() {
        def original = entry()
        ModelCatalog.assemble([:], [original], NAMING_LIMITS).pinned(original.registration().identity()).orElseThrow()
    }

    private static ScopedRouteKey.Block block(Map fields) {
        ScopedRouteKey.Block.projected(utf8(fields.kind), utf8(fields.content))
    }

    private static UnaryOperator<Bytes> hmac() {
        { Bytes framed ->
            def mac = Mac.getInstance('HmacSHA256')
            mac.init(new SecretKeySpec(HMAC_KEY, 'HmacSHA256'))
            Bytes.copyOf(mac.doFinal(framed.toArray()))
        } as UnaryOperator
    }

    private static String expectedKey(description, String partition, String marker, List<Map> blocks) {
        def revision = description.registration().identity().revision().text().getBytes('UTF-8')
        def base = MessageDigest.getInstance('SHA-256')
        base.update(frame('model-prefix-v2'.getBytes('UTF-8')))
        base.update(frame(revision))
        base.update(frame(description.semantics().toArray()))
        base.update(frame('tools_offered'.getBytes('UTF-8')))
        base.update(frame('separator'.getBytes('UTF-8')))
        base.update(frame(marker.getBytes('UTF-8')))
        blocks.each {
            base.update(frame(it.kind.getBytes('UTF-8')))
            base.update(frame(it.content.getBytes('UTF-8')))
        }
        def route = frames('model-cache-v2'.getBytes('UTF-8'),
            partition == null ? new byte[0] : partition.getBytes('UTF-8'),
            DOMAIN.getBytes('UTF-8'), revision, base.digest())
        def digest = hmac().apply(Bytes.copyOf(route)).toArray()
        'pc1_' + Base64.urlEncoder.withoutPadding().encodeToString(digest)
    }

    private static byte[] frames(byte[]... fields) {
        def output = new ByteArrayOutputStream()
        fields.each { output.write(frame(it)) }
        output.toByteArray()
    }

    private static byte[] frame(byte[] field) {
        def output = new ByteArrayOutputStream()
        new DataOutputStream(output).with {
            writeLong(field.length)
            write(field)
        }
        output.toByteArray()
    }
}
