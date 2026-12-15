package org.libprunus.ai.cache

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.request.fixture.RequestTestData.*

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.libprunus.ai.cache.PrefixDigest.Block
import org.libprunus.ai.cache.PrefixDigest.FramingDomain
import org.libprunus.ai.cache.PrefixDigest.PrefixInput
import org.libprunus.ai.cache.PrefixDigest.RouteDigestInput
import org.libprunus.ai.cache.encoding.FramedBytes
import org.libprunus.ai.identity.CacheDomain
import org.libprunus.ai.identity.ModelRevision
import org.libprunus.ai.request.MediaType
import org.libprunus.ai.routing.CachePartition
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class PrefixDigestAlgorithmSpec extends Specification {
    private static final Bytes FIXTURE_KEY = Bytes.copyOf((0..31) as byte[])

    def "authenticates exact single frames for #partition in #domain and emits an unpadded key and LF marker"(String partition, String domain, String partitionField, String domainField, String expectedMarker, String expectedKey) {
        given:
        List<String> authenticated = []
        def hmac = { Bytes framed ->
            authenticated.add(hex(framed))
            def mac = Mac.getInstance('HmacSHA256')
            mac.init(new SecretKeySpec(FIXTURE_KEY.toArray(), 'HmacSHA256'))
            Bytes.copyOf(mac.doFinal(framed.toArray()))
        } as HmacSha256

        when:
        def scope = CacheScope.of(Optional.ofNullable(partition).map { CachePartition.of(utf8(it)) }, new CacheDomain(domain))
        def marker = PrefixDigest.separator(scope, FramingDomain.SINGLE, hmac)
        def input = new RouteDigestInput(scope, FramingDomain.SINGLE, new ModelRevision('r1'), FIXTURE_KEY)
        def key = PrefixDigest.optimizationKey(PrefixDigest.route(input, hmac))

        then:
        verifyAll {
            marker == utf8('pc-sep-v1:' + expectedMarker + '\n')
            key == 'pc1_' + expectedKey
            authenticated == [
                '00000000000000126d6f64656c2d736570617261746f722d7631' + partitionField + domainField,
                '000000000000000e6d6f64656c2d63616368652d7632' + partitionField + domainField +
                    '000000000000000272310000000000000020000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f'
            ]
        }

        where:
        partition | domain || partitionField | domainField | expectedMarker | expectedKey
        null             | 'cache-a'     || '0000000000000000'                   | '000000000000000763616368652d61'  | 'CIQQY8tS60B-Aai0Y09Cri5ntyW2xH8bPJ5XtpmhZ88' | '7RyLvCfl-3zVOn_jSpGuaFNfgTf4j3kjt9T858pjIpY'
        'tenant-a'       | 'cache-a'     || '000000000000000874656e616e742d61'   | '000000000000000763616368652d61'  | 'EprRSp4RnWuqjI64YXTe13hyhGDhkLxtwOALdgnquwk' | '0m9CRO66Ld-gUuCrC3m3r3IZI_vZSbf2vcgnJI7jBRw'
        null             | 'cache-b'     || '0000000000000000'                   | '000000000000000763616368652d62'  | 'O9bGVgiMOerpqAjfwqVbTs_ONiToMiT3PJ5vtZ2sne0' | 'lXk-rwwSxOiALXkkzR715H32i-P59nX9xMY12JEueNU'
    }

    def "binds #change into the exact base digest"(String change, String revision, String separator, String mime, String tool, String shared, String run, String expected) {
        given:
        def blocks = [block('tool', tool), Block.media(new MediaType('image/' + mime), Bytes.copyOf(new byte[DIGEST_BYTES]))]
        if (run != '') {
            blocks.add(block('run-instructions', run))
        }
        blocks.add(block('shared', shared))
        def offer = offeredTools()

        when:
        def input = PrefixInput.builder().revision(new ModelRevision(revision)).semantics(FIXTURE_KEY).toolOffer(offer)
            .marker(utf8(separator)).blocks(blocks).build()
        def actual = PrefixDigest.base(input)

        then:
        hex(actual) == expected

        where:
        change | revision | separator | mime | tool | shared | run || expected
        'empty marker'     | 'r1'            | ''               | 'png'       | 'tool-a'    | 'shared-a'    | ''         || '20822f5d501179eff5ed110562e1cb6c5a3a3914d5ffcc9c18d3a1de5a0cfcd6'
        'equivalent MIME case' | 'r1' | '' | 'PnG' | 'tool-a' | 'shared-a' | '' || '20822f5d501179eff5ed110562e1cb6c5a3a3914d5ffcc9c18d3a1de5a0cfcd6'
        'revision'         | 'r2'            | ''               | 'png'       | 'tool-a'    | 'shared-a'    | ''         || '7b3154f0dcfddcb9f6809233fa3030516715f52b07aa3d87ceae8d7b89f4a450'
        'LF marker'        | 'r1'            | '\n'             | 'png'       | 'tool-a'    | 'shared-a'    | ''         || '25e0909184b2ca4449ab8d785b7911d4565efc5375c780ecc9ad8042cfe90556'
        'CRLF marker'      | 'r1'            | '\r\n'           | 'png'       | 'tool-a'    | 'shared-a'    | ''         || '3a9215575a06e819ec3f6983e8964f38917cd9bae37fddf64a828d8fbdb451d1'
        'MIME'             | 'r1'            | ''               | 'jpeg'      | 'tool-a'    | 'shared-a'    | ''         || '96be5c655f61010a15cdfc09672432eb45f1b2f6a5bda74fdf7dedc85d663642'
        'tool bytes'       | 'r1'            | ''               | 'png'       | 'tool-b'    | 'shared-a'    | ''         || 'b3e9b6a824e3ee7827422f927174a4b6dc836478ccea89f978fc3656ae843bd6'
        'common value'     | 'r1'            | ''               | 'png'       | 'tool-a'    | 'shared-b'    | ''         || 'c7b39c6eaf5f8bb04bf8fec970b25404d23d1fc9e812aff8f5b8bd1a508ab614'
        'run instructions' | 'r1'            | ''               | 'png'       | 'tool-a'    | 'shared-a'    | 'Run now.' || '2f22891354c625998f0fe336530bbaa4c51da7c7fa463ae5beb9208b19abdb27'
    }

    def "supplied blocks are copied while owned blocks are retained and a later change to the supplied list leaves the digest"() {
        given:
        def supplied = [block('tool', 'tool-a'), block('shared', 'shared-a')]
        def owned = List.copyOf([block('tool', 'tool-a'), block('shared', 'shared-a')])
        def builder = { PrefixInput.builder().revision(new ModelRevision('r1')).semantics(FIXTURE_KEY).toolOffer(offeredTools()) }
        def copied = builder().blocks(supplied).build()
        def retained = builder().ownedBlocks(owned).build()
        def expected = hex(PrefixDigest.base(copied))

        when:
        supplied.clear()

        then:
        verifyAll {
            hex(PrefixDigest.base(copied)) == expected
            hex(PrefixDigest.base(retained)) == expected
            !copied.blocks.is(supplied)
            copied.blocks.size() == 2
            retained.blocks.is(owned)
        }
    }

    def "an owned block list past the item cap is refused like a supplied one"() {
        given:
        def blocks = List.copyOf((1..3).collect { block('shared', 'shared-' + it) })
        def builder = PrefixInput.builder(withItems(2)).revision(new ModelRevision('r1')).semantics(FIXTURE_KEY)
            .toolOffer(offeredTools())

        when:
        builder.ownedBlocks(blocks).build()

        then:
        thrown(IllegalArgumentException)
    }

    def "supplying the same blocks both as copied and as owned is refused"() {
        given:
        def blocks = List.copyOf([block('shared', 'shared-a')])
        def builder = PrefixInput.builder().revision(new ModelRevision('r1')).semantics(FIXTURE_KEY)
            .toolOffer(offeredTools()).blocks(blocks).ownedBlocks(blocks)

        when:
        builder.build()

        then:
        thrown(IllegalArgumentException)
    }

    def "frames UTF-8 and empty fields without conflating adjacent byte sequences"() {
        given:
        def first = utf8('é')
        def second = utf8('🪁')

        when:
        def framed = FramedBytes.encode(first, utf8(''), second)

        then:
        hex(framed) == '0000000000000002c3a900000000000000000000000000000004f09faa81'
    }

    private static Block block(String kind, String content) {
        new Block(utf8(kind), utf8(content))
    }

    private static String hex(Bytes value) {
        HexFormat.of().formatHex(value.toArray())
    }
}
