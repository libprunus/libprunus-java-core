package org.libprunus.ai.cache

import static org.libprunus.ai.cache.fixture.CacheTestData.nestedPartition
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.request.fixture.RequestTestData.*

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.libprunus.ai.cache.PrefixDigest.Block
import org.libprunus.ai.cache.PrefixDigest.FramingDomain
import org.libprunus.ai.cache.PrefixDigest.PrefixInput
import org.libprunus.ai.cache.PrefixDigest.RouteDigestInput
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.CacheDomain
import org.libprunus.ai.identity.ModelRevision
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.request.MediaType
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.routing.CachePartition
import org.libprunus.ai.routing.fixture.TraversalGuardedInputs
import org.libprunus.ai.schema.Strictness
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonArray
import org.libprunus.json.JsonBoolean
import org.libprunus.json.JsonMember
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonString
import spock.lang.Specification

class PrefixDigestSpec extends Specification {
    private static final Bytes SEMANTICS = Bytes.copyOf((0..31) as byte[])
    private static final ModelRevision REVISION = new ModelRevision('fixture-model')
    private static final String ARGUMENTS =
        '{"additionalProperties":false,"properties":{"code":{"type":"string"}},"required":["code"],"type":"object"}'
    private static final String SCHEMA =
        '{"additionalProperties":false,"properties":{"label":{"type":"string"}},"required":["label"],"type":"object"}'
    private static final String SHARED = '{"name":"catalog","value":"' + ('violet tile ' * 2048) + '"}'
    private static final String FIRST_MARKER = 'pc-sep-v1:VFfewWBJ2hdcbKxuzUIgLJ5JZshjF8oVqUuE_irKqYg\n'

    def "pins the separator digests and optimization key for the single-layer framing of #tenant"(String tenant, String marker, String base, String route, String key) {
        given:
        def hmac = fixtureHmac()
        def blocks = fixtureBlocks(utf8('{"description":"Read the label of a sample.","name":"lookup_label","schema":' + ARGUMENTS + '}'))

        when:
        def actual = digests(tenant, blocks, hmac)

        then:
        actual == [utf8(marker + '\n'), base, route, key]

        where:
        tenant | marker || base | route | key
        'fixture-a'   | 'pc-sep-v1:VFfewWBJ2hdcbKxuzUIgLJ5JZshjF8oVqUuE_irKqYg'             || '7900bfde457adb683b82bb56845bf08ee26936182ac7bddfe83d301ee18d183d'   | 'd0d9c8571c60677ac19791b2008813431fe8bc576449390b11b27f41c569168a'   | 'pc1_0NnIVxxgZ3rBl5GyAIgTQx_ovFdkSTkLEbJ_QcVpFoo'
        'fixture-b'   | 'pc-sep-v1:zdbZ_tWSnIe0C_jCZkP4MrNLfTop6XPoiP-QBwBKLkM'             || '6b9f7d889658aa67d19932645daacbafe3582bb8c13ef0301900ca62bc13f9c6'   | '38caeaa2f3d7c7a9054912809fa7743eb13f7669729f4117533509ff788de582'   | 'pc1_OMrqovPXx6kFSRKAn6d0PrE_dmlyn0EXUzUJ_3iN5YI'
    }

    def "binds media type and content digest into the framing vector for #tenant"(String tenant, String base) {
        given:
        def tool = utf8('{"description":"Read the label of a sample.","name":"lookup_label","schema":' + ARGUMENTS + '}')

        when:
        def blocks = fixtureBlocks(tool)
        blocks.add(3, Block.media(new MediaType('image/png'), unhex('ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad')))
        def actual = digests(tenant, blocks, fixtureHmac())

        then:
        actual[1] == base

        where:
        tenant || base
        'fixture-a'   || '13ece73943e19dca57d25de67bed7bcd5ff3b29a3b28719d59f2760aa05cbbe8'
        'fixture-b'   || '722e6aa935ac1a9c16f31b70a2a4a73e966ae3ffc0ff4f8cfc4e14627da6136f'
    }

    def "pins the separator digests and optimization key for a nested partition"() {
        given:
        def hmac = fixtureHmac()
        def blocks = [block('instruction', 'Reply briefly.')]

        when:
        def partition = nestedPartition('fixture-a', 'team-1')
        def scope = CacheScope.of(Optional.of(CachePartition.of(partition)), new CacheDomain('fixture-domain'))
        def marker = PrefixDigest.separator(scope, FramingDomain.NESTED, hmac)
        def base = PrefixDigest.base(prefix(marker, blocks, new ToolOffer.AnswerOnly()))
        def input = new RouteDigestInput(scope, FramingDomain.NESTED, REVISION, base)
        def route = PrefixDigest.route(input, hmac)
        def key = PrefixDigest.optimizationKey(route)

        then:
        verifyAll {
            marker == utf8('pc-sep-v1:nOcC8_I7mlb4AhEVJgd3b4wOcBBx2ml2_HY_3egVzDI\n')
            hex(base) == '248795acccbb181ca8bdfaffa138c2eb22554b00c76556af110ba2e86b7e08fe'
            hex(route) == '05c08b3a2cdebf3b1cb4869145259f3c14c7fedf7f2be7e2e7f144b4b4b63255'
            key == 'pc1_BcCLOizevzsctIaRRSWfPBTH_t9_K-fi5_FEtLS2MlU'
        }
    }

    def "pins the tool projection bytes and digests when tool strictness is #strictness"(Strictness strictness, boolean strict, String base, String route, String key) {
        given:
        def inputSchema = new JsonObject([
            new JsonMember('type', new JsonString('object')),
            new JsonMember('required', new JsonArray([new JsonString('code')])),
            new JsonMember('properties', new JsonObject([new JsonMember('code',
                new JsonObject([new JsonMember('type', new JsonString('string'))]))])),
            new JsonMember('additionalProperties', JsonBoolean.FALSE)
        ])
        def authored = toolBuilder(description: 'Read the label of a sample.', inputSchema: inputSchema, strictness: strictness).build()

        when:
        def projected = CacheBlockBytes.ToolBlock.builder(ConstructionBounds.PROFILE).name('lookup_label')
            .description(authored.description()).inputSchema(authored.inputSchema()).strictness(authored.strictness())
            .hints(new JsonObject([])).build()
        def toolBytes = CacheBlockBytes.tool(projected, 4_096)
        def actual = digests('fixture-a', fixtureBlocks(toolBytes), fixtureHmac())

        then:
        verifyAll {
            toolBytes == utf8('{"description":"Read the label of a sample.","name":"lookup_label","schema":' + ARGUMENTS + ',"strict":' + strict + '}')
            actual == [utf8(FIRST_MARKER), base, route, key]
        }

        where:
        strictness | strict || base | route | key
        Strictness.STRICT     | true           || '161cd79d311e4a81621157cd6c415847973840742861d845603e901245293aa4'   | 'b5b3e81968ef9572df3fe0e23fdadb73197cc8f3273623cc3ba6c932d1d848d1'   | 'pc1_tbPoGWjvlXLfP-DiP9rbcxl8yPMnNiPMO6bJMtHYSNE'
        Strictness.RELAXED    | false          || '3c8adf9f313c994a21b7756094c2a937e066dc9fe40213f6c7cfdb52ff074862'   | '0b1af469516a20a0ea62d5972af2cd948c735a977f20953d0d6ef9bf5c53b064'   | 'pc1_Cxr0aVFqIKDqYtWXKvLNlIxzWpd_IJU9DW75v1xTsGQ'
    }

    def "retains the first tenant's digests after processing a different tenant with an independent HMAC"() {
        given:
        def tool = utf8('{"description":"Read the label of a sample.","name":"lookup_label","schema":' + ARGUMENTS + '}')
        def blocks = fixtureBlocks(tool)

        when:
        def first = digests('fixture-a', blocks, fixtureHmac())
        def second = digests('fixture-b', blocks, fixtureHmac())
        def repeated = digests('fixture-a', blocks, fixtureHmac())

        then:
        verifyAll {
            first[3] == 'pc1_0NnIVxxgZ3rBl5GyAIgTQx_ovFdkSTkLEbJ_QcVpFoo'
            second[3] == 'pc1_OMrqovPXx6kFSRKAn6d0PrE_dmlyn0EXUzUJ_3iN5YI'
            repeated == first
        }
    }

    def "uses an empty marker frame when the independent profile does not supply a marker"() {
        given:
        def input = prefixBuilder().blocks([block('instruction', 'Reply briefly.')]).build()

        expect:
        hex(PrefixDigest.base(input)) == '725c939aedc9c185352e4520b3dc7e9f316b34c60038b844f8637de10937d24a'
    }

    def "leaves the selected base and its route key unchanged when only the later input changes"() {
        given:
        def scope = CacheScope.of(Optional.of(CachePartition.of(utf8('fixture-a'))), new CacheDomain('fixture-domain'))
        def stable = [block('instruction', 'Reply briefly.')]
        def first = stable + block('user', 'item A')
        def next = stable + block('user', 'item B')
        int prefixLength = stable.size()
        def hmac = fixtureHmac()

        when:
        def firstBase = PrefixDigest.base(prefixBuilder().blocks(first.take(prefixLength)).build())
        def nextBase = PrefixDigest.base(prefixBuilder().blocks(next.take(prefixLength)).build())
        def firstRoute = PrefixDigest.route(new RouteDigestInput(scope, FramingDomain.SINGLE, REVISION, firstBase), hmac)
        def nextRoute = PrefixDigest.route(new RouteDigestInput(scope, FramingDomain.SINGLE, REVISION, nextBase), hmac)
        def includedFirst = PrefixDigest.base(prefixBuilder().blocks(first).build())
        def includedNext = PrefixDigest.base(prefixBuilder().blocks(next).build())

        then:
        verifyAll {
            hex(firstBase) == '725c939aedc9c185352e4520b3dc7e9f316b34c60038b844f8637de10937d24a'
            firstBase == nextBase
            firstRoute == nextRoute
            includedFirst != includedNext
        }
    }

    def "accepts the configured number of prefix blocks exactly at the item cap"() {
        given:
        def bounds = withItems(2)
        def blocks = [block('instruction', 'one'), block('user', 'two')]

        when:
        def configured = prefixBuilder(bounds).blocks(blocks).build()
        def defaultBound = prefixBuilder().blocks(blocks).build()

        then:
        PrefixDigest.base(configured) == PrefixDigest.base(defaultBound)
    }

    def "prefix input spends an incomplete builder after reporting its missing revision"() {
        given:
        def builder = PrefixDigest.PrefixInput.builder()
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def missing = thrown(IllegalArgumentException)
        missing.message == 'Model revision is required'

        when:
        builder.build()

        then:
        def spent = thrown(IllegalStateException)
        spent.message == 'The builder has already been used'
        log.assertEvents([[RefusalRule.REQUIRED.label(), 'model revision'],
            [RefusalRule.BUILDER_LIFECYCLE.label(), 'prefix input']])

        cleanup:
        log?.close()
    }

    def "refuses one prefix block above the configured cap before reading the list"() {
        given:
        def bounds = withItems(2)
        def blocks = TraversalGuardedInputs.unreadableList(3)
        def builder = prefixBuilder(bounds).blocks(blocks)
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'cache blocks')

        cleanup:
        log?.close()
    }

    def "refuses #entry when it receives a #size-byte digest"(DigestEntry entry, String subject, int size) {
        given:
        def digest = Bytes.copyOf(new byte[size])
        def scope = CacheScope.of(Optional.empty(), new CacheDomain('fixture-domain'))
        def log = new RefusalLogCapture()

        when:
        switch (entry) {
            case DigestEntry.PREFIX -> PrefixInput.builder().semantics(digest)
            case DigestEntry.ROUTE -> new RouteDigestInput(scope, FramingDomain.SINGLE, REVISION, digest)
            case DigestEntry.KEY -> PrefixDigest.optimizationKey(digest)
        }

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Cache digest must be 32 bytes'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), subject)

        cleanup:
        log?.close()

        where:
        entry              | subject                 | size
        DigestEntry.PREFIX | 'description semantics' | 31
        DigestEntry.PREFIX | 'description semantics' | 33
        DigestEntry.ROUTE      | 'base digest'           | 31
        DigestEntry.ROUTE      | 'base digest'           | 33
        DigestEntry.KEY      | 'route digest'          | 31
        DigestEntry.KEY      | 'route digest'          | 33
    }

    def "refuses a missing HMAC and scrubs a throwing HMAC operation"(boolean missing, RefusalRule rule, String message) {
        given:
        def probe = 'hmac-probe-private-scope'
        HmacSha256 hmac = missing ? null : ({ Bytes ignored ->
            def raw = new IllegalStateException(probe, new IllegalArgumentException(probe))
            raw.addSuppressed(new IllegalStateException(probe))
            throw raw
        } as HmacSha256)
        def scope = CacheScope.of(Optional.empty(), new CacheDomain('fixture-domain'))
        def log = new RefusalLogCapture()

        when:
        PrefixDigest.separator(scope, FramingDomain.SINGLE, hmac)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        failure.cause == null
        failure.suppressed.length == 0
        log.assertRefusal(rule.label(), 'cache hmac', probe)

        cleanup:
        log?.close()

        where:
        missing || rule                 | message
        true    || RefusalRule.REQUIRED | 'Cache hmac is required'
        false   || RefusalRule.FAILED   | 'Cache HMAC failed'
    }

    private static PrefixInput.Builder prefixBuilder(ConstructionBounds bounds = ConstructionBounds.PROFILE) {
        PrefixInput.builder(bounds).revision(REVISION).semantics(SEMANTICS).toolOffer(new ToolOffer.AnswerOnly())
    }

    private static List digests(String tenant, List<Block> blocks, HmacSha256 hmac) {
        def scope = CacheScope.of(Optional.of(CachePartition.of(utf8(tenant))), new CacheDomain('fixture-domain'))
        def marker = PrefixDigest.separator(scope, FramingDomain.SINGLE, hmac)
        def base = PrefixDigest.base(prefix(marker, blocks, offeredTools()))
        def input = new RouteDigestInput(scope, FramingDomain.SINGLE, REVISION, base)
        def route = PrefixDigest.route(input, hmac)
        [marker, hex(base), hex(route), PrefixDigest.optimizationKey(route)]
    }

    private static PrefixInput prefix(Bytes marker, List<Block> blocks, ToolOffer offer) {
        PrefixInput.builder().revision(REVISION).semantics(SEMANTICS).toolOffer(offer)
            .marker(marker).blocks(blocks).build()
    }

    private static List<Block> fixtureBlocks(Bytes tool) {
        [new Block(utf8('tool'), tool), block('instruction', 'Choose a label for the sample.'), block('schema', SCHEMA), block('shared', SHARED)]
    }

    private static Block block(String kind, String content) {
        new Block(utf8(kind), utf8(content))
    }

    private static HmacSha256 fixtureHmac() {
        { Bytes input ->
            def mac = Mac.getInstance('HmacSHA256')
            mac.init(new SecretKeySpec((0..31) as byte[], 'HmacSHA256'))
            Bytes.copyOf(mac.doFinal(input.toArray()))
        } as HmacSha256
    }

    private static Bytes unhex(String value) {
        Bytes.copyOf(HexFormat.of().parseHex(value))
    }

    private static String hex(Bytes value) {
        HexFormat.of().formatHex(value.toArray())
    }
    private enum DigestEntry {
        PREFIX, ROUTE, KEY
    }
}
