package org.libprunus.ai.cache.encoding

import static org.libprunus.ai.catalog.fixture.CatalogTestData.*
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.model
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.registeredEndpoint
import static org.libprunus.ai.request.fixture.RequestTestData.utf8
import static org.libprunus.ai.routing.fixture.RoutingTestData.*

import java.time.Duration
import org.libprunus.ai.catalog.*
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.AccountId
import org.libprunus.ai.identity.CacheDomain
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.identity.InstanceId
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.reasoning.ReasoningEffort
import org.libprunus.ai.routing.CacheIsolation
import org.libprunus.ai.routing.SlotMode
import org.libprunus.ai.search.DomainName
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ModelDescriptionSemanticsSpec extends Specification {
    private static final int BYTE_BUDGET = 32_768
    private static final long OUTSIDE_SAFE_INTEGER = 9_007_199_254_740_993L
    private static final String V1_JSON = '{"capabilities":{"operations":{"generate":["single"]},"reasoning":{"efforts":["none"],"mayOmit":true,"protectedBlocks":[],"summari' +
        'es":false},"search":{"canForceSearch":false,"domains":{"network":"all"}},"toolsAndOutput":{"answers":["text"],"media":[],"schema":' +
        '[],"strictness":[],"tools":["none"]}}' +
        ',"destination":{"account":"kite-account","cacheDomain":"paper-kite-cache","endpoint":"kite-endpoint","isolation":"shared","origin"' +
        ':"https://example.org","receiver":"kite-receiver"}' +
        ',"modelRevision":"edition-1"' +
        ',"processing":[{"cache":{"allowedUses":["reuse"],"boundaries":["version"],"clearControls":[],"domain":"single-cache","mechanism":"' +
        'automatic","reuseControls":["automatic"]},"id":"single-kite","reconciliation":{"duration":"PT1M","start":"sent_commit"},"residency' +
        '":{"endpoint":"kite-endpoint","processing":"single-kite","processingRegions":{"allowed":["kite-region"],"guarantee":"pinned_region' +
        '"},"retentionRegions":{"allowed":["kite-region"],"guarantee":"pinned_region"}},"resources":{"limits":[{"kind":"input","maximum":"9' +
        '007199254740993","scope":{"delivery":"single","operation":"generate","processing":"single-kite"},"unit":"tokens"}],"physical":[]}}' +
        ']' +
        ',"protocol":"kite-protocol"' +
        ',"remoteModel":"Café 🪁"' +
        ',"routes":[{"cache":{"allowedUses":["reuse"],"profiles":[{"allowedUses":["reuse"],"boundaries":["version"],"clearControls":[],"dom' +
        'ain":"single-cache","mechanism":"automatic","reuseControls":["automatic"]}]},"delivery":"single","operation":"generate","processin' +
        'g":"single-kite","retention":{"prompt_cache":{"erasures":[{"destination":{"account":"kite-account","endpoint":"kite-endpoint","rec' +
        'eiver":"kite-receiver"},"method":"erase-kite","route":{"delivery":"single","operation":"generate","processing":"single-kite"}}],"m' +
        'aximumRetention":"PT1M","minimumLife":"PT0S","verifiedErasure":true}},"transport":{"encodedRequestBytes":8192,"reception":{"bodyId' +
        'le":"PT2S","decodedBytes":262144,"headerBytes":32768,"headerCount":100,"jsonDepth":8,"observationBytes":128,"recordBytes":4096,"records":32,"wireBytes":65536}}}]' +
        ',"toolNamingRule":{"id":"kite-naming","maximumLength":64}' +
        ',"version":"model-description-semantics-v1"}'
    private static final String V1_SHA256 = '290709b001d72662233fb33a0bdea5c5128d8acc3c905bd8db3b73c37ac7bf8a'

    def "hashes the canonical v1 document at its exact UTF-8 byte budget"() {
        given:
        def registration = goldenRegistration()
        def endpoint = registeredEndpoint()
        def expected = utf8(V1_JSON)

        when:
        def digest = ModelDescriptionSemantics.digest(registration, endpoint, NAMING_LIMITS, expected.size())

        then:
        hex(digest) == V1_SHA256
    }

    def "refuses one byte below the populated v1 document even though its code points fit"() {
        given:
        def registration = goldenRegistration()
        def endpoint = registeredEndpoint()
        int maximumBytes = utf8(V1_JSON).size() - 1
        def log = new RefusalLogCapture()

        when:
        ModelDescriptionSemantics.digest(registration, endpoint, NAMING_LIMITS, maximumBytes)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Model description semantics exceeds the byte limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'model description semantics')

        cleanup:
        log?.close()
    }

    def "hashes the same route and processing facts after registration order or display name changes"() {
        given:
        def original = model()
        def endpoint = registeredEndpoint()
        def reversed = new LinkedHashMap()
        original.routes().entrySet().toList().reverse().each { reversed.put(it.key, it.value) }
        def reordered = model(routes: reversed, processing: original.processing().reverse())
        def renamed = model(displayName: 'New display name 🪁')

        when:
        def originalDigest = digest(original, endpoint)
        def reorderedDigest = digest(reordered, endpoint)
        def renamedDigest = digest(renamed, endpoint)

        then:
        verifyAll {
            originalDigest.size() == 32
            reorderedDigest == originalDigest
            renamedDigest == originalDigest
        }
    }

    def "binds the registered erasure method while excluding raw proof bytes"() {
        given:
        def endpoint = registeredEndpoint()
        def original = goldenRegistration()
        def changedEvidence = goldenRegistration(Bytes.copyOf([0x10, 0xFF] as byte[]))
        def changedMethod = goldenRegistration(Bytes.copyOf([0xAB, 0x0C] as byte[]), 'other-erase-method')

        when:
        def originalDigest = digest(original, endpoint)
        def changedEvidenceDigest = digest(changedEvidence, endpoint)
        def differentDigest = digest(changedMethod, endpoint)

        then:
        verifyAll {
            originalDigest == changedEvidenceDigest
            originalDigest != differentDigest
        }
    }

    def "hashes original region members in canonical order independently of the supplied order"() {
        given:
        def endpoint = registeredEndpoint()
        def first = new RegionId('zion')
        def second = new RegionId('east')
        def ascii = new RegionId('ark')
        def coverage = new RegionCoverage([first, second, ascii] as Set, Residency.PINNED_REGION)
        def reverse = new RegionCoverage([ascii, second, first] as Set, Residency.PINNED_REGION)
        def firstProfile = processingBuilder(SINGLE, 1).residency(residencyBuilder(SINGLE)
            .processingRegions(coverage).build()).build()
        def secondProfile = processingBuilder(SINGLE, 1).residency(residencyBuilder(SINGLE)
            .processingRegions(reverse).build()).build()
        def firstModel = model(processing: [firstProfile, processing(BATCH, 1)])
        def secondModel = model(processing: [secondProfile, processing(BATCH, 1)])

        when:
        def one = digest(firstModel, endpoint)
        def two = digest(secondModel, endpoint)

        then:
        verifyAll {
            hex(one) == '2b10dce9b567b988d22c7ef3260cc2d731a28072f7d2b69ebc036be6a8102398'
            one == two
        }
    }

    def "refuses Unicode at the original region entry"() {
        given:
        def log = new RefusalLogCapture()

        when:
        new RegionId('🪁')

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid region'
        log.assertRefusal(RefusalRule.INVALID_SYNTAX.label(), 'region')

        cleanup:
        log?.close()
    }

    def "changes the description digest when protected block constraints are reordered"() {
        given:
        def scopes = Set.of(new CapabilityScope(SINGLE, Optional.empty()))
        def first = protectedBlockBuilder('z-original').scopes(scopes).build()
        def second = protectedBlockBuilder('a-original').scopes(scopes).build()
        def original = model(reasoning: reasoningBuilder([first, second]).build())
        def changed = model(reasoning: reasoningBuilder([second, first]).build())
        def endpoint = registeredEndpoint()

        when:
        def originalDigest = digest(original, endpoint)
        def changedDigest = digest(changed, endpoint)

        then:
        originalDigest != changedDigest
    }

    def "hashes canonical named search domains under their registered mode"() {
        given:
        def named = new SearchDomains.Named([new DomainName('z.example.org'), new DomainName('a.example.org')])
        def original = model()
        def changed = model(search: SearchCapabilities.builder().domains([(SearchMode.NETWORK): named]).build())
        def endpoint = registeredEndpoint()

        when:
        def base = digest(original, endpoint)
        def actual = digest(changed, endpoint)

        then:
        verifyAll {
            hex(actual) == '38824c3fb49631a6c0425365c153eb8f3b168ca85edbf46065131e3875bb1a88'
            actual != base
        }
    }

    def "hashes remote and local embedding shapes with the local pooling and normalization"() {
        given:
        def endpoint = registeredEndpoint()
        def remote = embeddingModel(new EmbeddingProjection.Remote())
        def local = embeddingModel(new EmbeddingProjection.Local(Pooling.MEAN, VectorNormalization.L2))

        when:
        def remoteDigest = digest(remote, endpoint)
        def localDigest = digest(local, endpoint)

        then:
        verifyAll {
            hex(remoteDigest) == '16d9bfc8dd5f55792e7e42a3a401d305f683ef3e972c3ae97bdc2875beb9afbf'
            hex(localDigest) == 'feff9d1ff2777f857750be05dc4e377816b84936b3d480c7a201c49707c33cf2'
        }
    }

    def "changing the reception #field alone changes the description digest"() {
        given:
        def original = model()
        def route = original.routes().get(SINGLE)
        def reception = receptionBuilder([wireBytes: route.transport().reception().wireBytes()] + changes).build()
        def changed = RouteConstraints.builder().retention(route.retention())
            .transport(new TransportLimits(route.transport().encodedRequestBytes(), reception)).cache(route.cache()).build()
        def endpoint = registeredEndpoint()

        when:
        def originalDigest = digest(original, endpoint)
        def changedDigest = digest(model(routes: original.routes() + [(SINGLE): changed]), endpoint)

        then:
        originalDigest != changedDigest

        where:
        field          | changes
        'header count' | [headerCount: 101]
        'header bytes' | [headerBytes: 32_769]
    }

    def "binds a typed change to #fact into the description digest"(ModelFact fact) {
        given:
        def original = model()
        def endpoint = registeredEndpoint()
        def originalRoute = original.routes().get(SINGLE)
        def originalBatch = original.routes().get(BATCH)
        def changedModel = switch (fact) {
            case ModelFact.REMOTE_MODEL -> model(remoteModel: 'other-model')
            case ModelFact.REVISION -> model(identity: new org.libprunus.ai.identity.ModelIdentity(original.identity().key(),
                new org.libprunus.ai.identity.ModelRevision('edition-2'), original.identity().descriptor()))
            case ModelFact.RETENTION -> model(routes: original.routes() + [(SINGLE): RouteConstraints.builder()
                .retention(retentionPolicyBuilder([(RetentionMechanism.PROMPT_CACHE): retentionBuilder(Duration.ZERO, Duration.ofSeconds(11)).build()]).build())
                .transport(originalRoute.transport()).cache(originalRoute.cache()).build()])
            case ModelFact.ENCODED_BYTES -> model(routes: original.routes() + [(SINGLE): RouteConstraints.builder()
                .retention(originalRoute.retention()).transport(new TransportLimits(8_193L, originalRoute.transport().reception()))
                .cache(originalRoute.cache()).build()])
            case ModelFact.RECORD_BYTE_LIMIT -> model(routes: original.routes() + [(SINGLE): RouteConstraints.builder()
                .retention(originalRoute.retention()).transport(new TransportLimits(8_192L, receptionBuilder(recordBytes: 4_097).build()))
                .cache(originalRoute.cache()).build()])
            case ModelFact.CACHE_INTENT -> model(routes: original.routes() + [(SINGLE): RouteConstraints.builder()
                .retention(originalRoute.retention()).transport(originalRoute.transport())
                .cache(new RouteCacheRestrictions(Set.of(CacheUse.DISABLED), originalRoute.cache().profiles())).build()])
            case ModelFact.BATCH_MEMBER_CAP -> model(routes: original.routes() + [(BATCH): RouteConstraints.builder()
                .retention(originalBatch.retention()).transport(originalBatch.transport()).cache(originalBatch.cache())
                .batch(new BatchLimits(9, Duration.ofMinutes(15))).build()])
            case ModelFact.RESOURCE_CONSTRAINTS -> model(processing: [processingBuilder(SINGLE, 1).resources(ResourceConstraints.builder()
                .limits([resourceLimit(kind: ResourceKind.INPUT, maximum: 1_001L, unit: ResourceUnit.TOKENS)]).physical([]).build()).build(),
                processing(BATCH, 1)])
            case ModelFact.SEARCH_COVERAGE -> model(search: SearchCapabilities.builder()
                .domains([(SearchMode.OFFLINE): new SearchDomains.All()]).build())
            default -> original
        }
        def baselineDestination = endpoint.destination()
        def changedEndpoint = switch (fact) {
            case ModelFact.CACHE_DOMAIN -> registeredEndpoint(cacheDomain: new CacheDomain('alternate-cache'))
            case ModelFact.ACCOUNT -> registeredEndpoint(destination: new DestinationBinding(baselineDestination.endpoint(),
                baselineDestination.receiver(), new AccountId('other-account')))
            case ModelFact.ISOLATION -> registeredEndpoint(isolation: CacheIsolation.VERIFIED_PRIVATE)
            default -> endpoint
        }

        when:
        def originalDigest = digest(original, endpoint)
        def changedDigest = digest(changedModel, changedEndpoint, fact == ModelFact.NAME_CAP ? 65 : 64)

        then:
        originalDigest != changedDigest

        where:
        fact << ModelFact.values()
    }

    def "changes the description digest when the physical #fact changes"(PhysicalFact fact) {
        given:
        def endpoint = registeredEndpoint()
        def original = physicalModel(PhysicalFact.BASELINE)
        def changed = physicalModel(fact)

        when:
        def before = digest(original, endpoint)
        def after = digest(changed, endpoint)

        then:
        before != after

        where:
        fact << (PhysicalFact.values().toList() - PhysicalFact.BASELINE)
    }

    def "changes the description digest when the #fact changes"(ReasoningFact fact) {
        given:
        def endpoint = registeredEndpoint()

        when:
        def before = digest(reasoningModel(ReasoningFact.BASELINE), endpoint)
        def after = digest(reasoningModel(fact), endpoint)

        then:
        before != after

        where:
        fact << (ReasoningFact.values().toList() - ReasoningFact.BASELINE)
    }

    def "hashes multiple reasoning labels in lexical order"() {
        given:
        def endpoint = registeredEndpoint()
        def reasoning = reasoningBuilder().efforts([ReasoningEffort.LOW, ReasoningEffort.HIGH] as Set).build()

        expect:
        hex(digest(goldenRegistration(Bytes.copyOf([0xAB, 0x0C] as byte[]), 'erase-kite', reasoning), endpoint)) == 'fb4d4e0ebee8965e124f50af7e21c6709cf6a9ccc06c98b7f7b835746921cb9b'
    }

    def "refuses #scenario before returning a description digest"() {
        given:
        def registration = model()
        def log = new RefusalLogCapture()

        when:
        ModelDescriptionSemantics.digest(registration, endpoint, limits, budget)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        scenario                  | endpoint                                                              | limits                                                         | budget      || rule                       | subject                       | message
        'foreign endpoint'        | registeredEndpoint(destination: destination('kite-account', new EndpointId('other-endpoint'))) | NAMING_LIMITS | BYTE_BUDGET || RefusalRule.CONSTRAINT     | 'registration endpoint'       | 'Registration endpoint differs from the destination'
        'missing compiled rule'   | registeredEndpoint() | ToolNameLimits.builder(ConstructionBounds.PROFILE).build() | BYTE_BUDGET || RefusalRule.CONSTRAINT     | 'tool naming rule'             | 'Tool naming rule is not registered'
        'projection entry budget' | registeredEndpoint() | NAMING_LIMITS | 1           || RefusalRule.LIMIT_EXCEEDED | 'model description semantics' | 'Model description semantics exceed the byte budget'
        'spent sort budget'       | registeredEndpoint() | NAMING_LIMITS | 621   || RefusalRule.LIMIT_EXCEEDED | 'model description semantics' | 'Model description semantics exceeds the byte limit'
    }

    private static ModelRegistration physicalModel(PhysicalFact fact) {
        def candidate = fact == PhysicalFact.CANDIDATE_INSTANCE ? slotCandidate(instance: new InstanceId('other-instance')) : slotCandidate()
        def limit = switch (fact) {
            case PhysicalFact.HARD_TASK_BOUND -> exclusiveLimit(hardTaskBound: Duration.ofSeconds(3))
            case PhysicalFact.EXCLUSIVE_LIMIT -> exclusiveLimit(maximumPredictedTokens: 9)
            default -> exclusiveLimit()
        }
        def registration = slotRegistration(candidates: Set.of(candidate), exclusiveLimits: [(candidate.physical()): limit])
        def topology = topologyBuilder(registration: registration, candidates: [candidate],
            mode: fact == PhysicalFact.SLOT_MODE ? SlotMode.AFFINITY : SlotMode.EXCLUSIVE).build()
        def scope = new CapabilityScope(SINGLE, Optional.empty())
        def original = processing(SINGLE, 1)
        def physical = new PhysicalResourceConstraint(scope, topology)
        def resources = ResourceConstraints.builder().limits(original.resources().limits()).physical([physical]).build()
        def single = processingBuilder(SINGLE, 1).resources(resources).build()
        model(processing: [single, processing(BATCH, 1)])
    }

    private static ModelRegistration reasoningModel(ReasoningFact fact) {
        def scope = new CapabilityScope(SINGLE, Optional.empty())
        def block = protectedBlockBuilder(fact == ReasoningFact.BLOCK_POSITION ? 'other-path' : 'original-path')
            .scopes(Set.of(fact == ReasoningFact.BLOCK_SCOPE ? new CapabilityScope(BATCH, Optional.empty()) : scope))
            .kind(fact == ReasoningFact.BLOCK_KIND ? ProtectedBlockKind.REDACTED_THINKING : ProtectedBlockKind.THINKING)
            .required(fact != ReasoningFact.BLOCK_REQUIRED_FLAG)
            .content(fact == ReasoningFact.BLOCK_CONTENT_PRESERVATION ? Preservation.NOT_APPLICABLE : Preservation.AS_RECEIVED)
            .signature(fact == ReasoningFact.BLOCK_SIGNATURE_PRESERVATION ? Preservation.NOT_APPLICABLE : Preservation.AS_RECEIVED).build()
        def reasoning = reasoningBuilder([block]).mayOmit(fact != ReasoningFact.OMISSION_POLICY).summaries(fact == ReasoningFact.SUMMARY_POLICY)
            .efforts(Set.of(fact == ReasoningFact.EFFORTS ? ReasoningEffort.HIGH : ReasoningEffort.NONE)).build()
        model(reasoning: reasoning)
    }

    private static ModelRegistration embeddingModel(EmbeddingProjection projection) {
        def route = new OperationRoute(Operation.EMBED, Delivery.SINGLE, SINGLE.processing())
        def profile = processing(route, 1)
        def capability = new EmbeddingCapability(4, Set.of(4, 8), projection)
        registrationBuilder(identity('kite', 'original'), 1, Set.of(Delivery.SINGLE))
            .operations(new OperationCapabilities([(Operation.EMBED): Set.of(Delivery.SINGLE)]))
            .processing([profile])
            .routes([(route): constraintsBuilder(route, profile, 1).embedding(capability).build()]).build()
    }

    private static ModelRegistration goldenRegistration(Bytes evidence = Bytes.copyOf([0xAB, 0x0C] as byte[]),
                                                        String method = 'erase-kite', ReasoningCapabilities reasoning = reasoningBuilder().build()) {
        def endpoint = registeredEndpoint()
        def erasure = verifiedErasure(destination: endpoint.destination(), method: new ErasureMethodId(method), evidence: evidence)
        def profile = processingBuilder(SINGLE, 1).resources(ResourceConstraints.builder()
            .limits([resourceLimit(kind: ResourceKind.INPUT, maximum: OUTSIDE_SAFE_INTEGER, unit: ResourceUnit.TOKENS)])
            .physical([]).build()).build()
        def original = constraints(SINGLE, profile, 1)
        def retention = retentionPolicyBuilder([(RetentionMechanism.PROMPT_CACHE):
            retentionBuilder(Duration.ZERO, Duration.ofMinutes(1), Set.of(erasure)).build()]).build()
        def route = RouteConstraints.builder().cache(original.cache()).transport(original.transport()).retention(retention).build()
        model(remoteModel: 'Café 🪁', reasoning: reasoning, deliveries: Set.of(Delivery.SINGLE), processing: [profile], routes: [(SINGLE): route])
    }

    private static Bytes digest(ModelRegistration registration, org.libprunus.ai.routing.EndpointRegistration endpoint, int nameLimit = 64) {
        ModelDescriptionSemantics.digest(registration, endpoint, namingLimits(nameLimit), BYTE_BUDGET)
    }

    private static String hex(Bytes value) {
        HexFormat.of().formatHex(value.toArray())
    }
    private enum ModelFact {
        REMOTE_MODEL,
        REVISION,
        RETENTION,
        ENCODED_BYTES,
        RECORD_BYTE_LIMIT,
        CACHE_INTENT,
        BATCH_MEMBER_CAP,
        RESOURCE_CONSTRAINTS,
        SEARCH_COVERAGE,
        CACHE_DOMAIN,
        ACCOUNT,
        ISOLATION,
        NAME_CAP
    }

    private enum PhysicalFact {
        BASELINE,
        SLOT_MODE,
        CANDIDATE_INSTANCE,
        HARD_TASK_BOUND,
        EXCLUSIVE_LIMIT
    }

    private enum ReasoningFact {
        BASELINE,
        BLOCK_KIND,
        BLOCK_REQUIRED_FLAG,
        BLOCK_CONTENT_PRESERVATION,
        BLOCK_SIGNATURE_PRESERVATION,
        BLOCK_SCOPE,
        BLOCK_POSITION,
        EFFORTS,
        OMISSION_POLICY,
        SUMMARY_POLICY
    }

}
