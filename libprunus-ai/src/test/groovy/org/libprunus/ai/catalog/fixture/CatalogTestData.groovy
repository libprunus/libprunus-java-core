package org.libprunus.ai.catalog.fixture

import java.time.Duration
import org.libprunus.ai.catalog.AdapterIdentity
import org.libprunus.ai.catalog.AdapterName
import org.libprunus.ai.catalog.AdapterVersion
import org.libprunus.ai.catalog.AnswerKind
import org.libprunus.ai.catalog.BatchLimits
import org.libprunus.ai.catalog.CacheBoundary
import org.libprunus.ai.catalog.CacheClearControl
import org.libprunus.ai.catalog.CacheMechanism
import org.libprunus.ai.catalog.CacheProfile
import org.libprunus.ai.catalog.CacheReuseControl
import org.libprunus.ai.catalog.CacheUse
import org.libprunus.ai.catalog.CapabilityScope
import org.libprunus.ai.catalog.ErasureMethodId
import org.libprunus.ai.catalog.ModelCatalog
import org.libprunus.ai.catalog.ModelRegistration
import org.libprunus.ai.catalog.OperationCapabilities
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.catalog.Preservation
import org.libprunus.ai.catalog.ProcessingProfile
import org.libprunus.ai.catalog.ProtectedBlockConstraint
import org.libprunus.ai.catalog.ProtectedBlockKind
import org.libprunus.ai.catalog.ProtocolBlockPosition
import org.libprunus.ai.catalog.ReasoningCapabilities
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.catalog.Reconciliation
import org.libprunus.ai.catalog.ReconciliationStart
import org.libprunus.ai.catalog.RegionCoverage
import org.libprunus.ai.catalog.RegionId
import org.libprunus.ai.catalog.Residency
import org.libprunus.ai.catalog.ResidencyPolicy
import org.libprunus.ai.catalog.ResourceConstraints
import org.libprunus.ai.catalog.ResourceKind
import org.libprunus.ai.catalog.ResourceLimit
import org.libprunus.ai.catalog.ResourceUnit
import org.libprunus.ai.catalog.RetentionBounds
import org.libprunus.ai.catalog.RetentionMechanism
import org.libprunus.ai.catalog.RetentionPolicy
import org.libprunus.ai.catalog.RouteCacheRestrictions
import org.libprunus.ai.catalog.RouteConstraints
import org.libprunus.ai.catalog.SearchCapabilities
import org.libprunus.ai.catalog.ToolCount
import org.libprunus.ai.catalog.ToolNameLimits
import org.libprunus.ai.catalog.ToolOutputCapabilities
import org.libprunus.ai.catalog.TransportLimits
import org.libprunus.ai.catalog.VerifiedErasure
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.identity.AccountId
import org.libprunus.ai.identity.CacheDomain
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.DescriptorId
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.identity.ModelIdentity
import org.libprunus.ai.identity.ModelKey
import org.libprunus.ai.identity.ModelRevision
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.identity.ProtocolId
import org.libprunus.ai.identity.ReceiverId
import org.libprunus.ai.identity.ToolNamingRuleId
import org.libprunus.ai.reasoning.ReasoningEffort
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.core.bytes.Bytes

final class CatalogTestData {
    static final int MAXIMUM_ITEMS = ConstructionBounds.PROFILE.items()
    static final int DIGEST_BYTES = 32
    static final ToolNamingRuleId NAMING_RULE = new ToolNamingRuleId('kite-naming')
    static final ToolNameLimits NAMING_LIMITS = namingLimits()

    static ToolNameLimits namingLimits(int maximum = 64) {
        ToolNameLimits.builder(ConstructionBounds.PROFILE).add(NAMING_RULE, maximum).build()
    }
    static final EndpointId ENDPOINT = new EndpointId('kite-endpoint')
    static final OperationRoute SINGLE = new OperationRoute(
        Operation.GENERATE, Delivery.SINGLE, new ProcessingId('single-kite'))
    static final OperationRoute BATCH = new OperationRoute(
        Operation.GENERATE, Delivery.BATCH, new ProcessingId('batch-kite'))

    static ModelIdentity identity(String key, String descriptor, ConstructionBounds bounds = ConstructionBounds.PROFILE) {
        new ModelIdentity(new ModelKey(key, bounds), new ModelRevision('edition-1', bounds), new DescriptorId(descriptor, bounds))
    }

    static ModelCatalog.Entry entry(Map fields = [:]) {
        def model = fields.getOrDefault('model', identity('kite', 'original'))
        def edition = fields.getOrDefault('edition', 1)
        def values = [
            registration: registration(model, edition), destination: destination('kite-account-' + edition),
            adapter: new AdapterIdentity(new AdapterName('kite-adapter'), new AdapterVersion('edition-' + edition)),
            semantics: Bytes.copyOf(HexFormat.of().parseHex(edition == 1 ? 'a7' * DIGEST_BYTES : '54' * DIGEST_BYTES))
        ] + fields
        new ModelCatalog.Entry(values.registration, values.destination, values.adapter, values.semantics)
    }

    static ResourceLimit resourceLimit(Map fields = [:]) {
        def values = [
            kind: ResourceKind.REQUEST, maximum: 1L, unit: ResourceUnit.BYTES,
            scope: new CapabilityScope(SINGLE, Optional.empty())
        ] + fields
        new ResourceLimit(values.kind, values.maximum, values.unit, values.scope)
    }

    static VerifiedErasure verifiedErasure(Map fields = [:]) {
        def values = [
            method: new ErasureMethodId('erase-kite'), destination: destination('kite-account'),
            route: SINGLE, evidence: Bytes.copyOf([1] as byte[])
        ] + fields
        VerifiedErasure.of(values.method, values.destination, values.route, values.evidence.toArray(), ConstructionBounds.PROFILE)
    }

    static DestinationBinding destination(String account, EndpointId endpoint = ENDPOINT) {
        new DestinationBinding(endpoint, new ReceiverId('kite-receiver'), new AccountId(account))
    }

    static ModelRegistration registration(ModelIdentity identity, int edition) {
        completeRegistrationBuilder(identity, edition).build()
    }

    static ModelRegistration.Builder completeRegistrationBuilder(ModelIdentity identity, int edition, ConstructionEntryPoint entry = ConstructionEntryPoint.DEFAULT,
                                                 ConstructionBounds bounds = ConstructionBounds.PROFILE) {
        def single = processing(SINGLE, edition)
        def batch = processing(BATCH, edition)
        registrationBuilder(identity, edition, Set.of(Delivery.SINGLE, Delivery.BATCH), entry, bounds)
            .processing([single, batch])
            .routes([(SINGLE): constraints(SINGLE, single, edition), (BATCH): constraints(BATCH, batch, edition)])
    }

    static ModelRegistration.Builder registrationBuilder(ModelIdentity identity, int edition,
                                                          Set<Delivery> deliveries = Set.of(Delivery.SINGLE, Delivery.BATCH),
                                                          ConstructionEntryPoint entry = ConstructionEntryPoint.DEFAULT,
                                                 ConstructionBounds bounds = ConstructionBounds.PROFILE) {
        (entry.invoke({ ModelRegistration.builder() }, { ModelRegistration.builder(bounds) }))
            .identity(identity).displayName('Kite inventory ' + edition).endpoint(ENDPOINT)
            .protocol(new ProtocolId('kite-protocol')).remoteModel('kite-model-' + edition)
            .namingRule(NAMING_RULE)
            .operations(new OperationCapabilities([(Operation.GENERATE): deliveries]))
            .toolsAndOutput(toolOutputBuilder().build())
            .search(SearchCapabilities.builder().domains([(SearchMode.NETWORK): new SearchDomains.All()]).build())
            .reasoning(reasoningBuilder().build())
    }

    static ToolOutputCapabilities.Builder toolOutputBuilder() {
        ToolOutputCapabilities.builder().tools(Set.of(ToolCount.NONE)).answers(Set.of(AnswerKind.TEXT))
            .strictness(Set.of()).schema(Set.of()).media(Set.of())
    }

    static ReasoningCapabilities.Builder reasoningBuilder(List<ProtectedBlockConstraint> blocks = [], ConstructionEntryPoint entry = ConstructionEntryPoint.DEFAULT,
                                                 ConstructionBounds bounds = ConstructionBounds.PROFILE) {
        (entry.invoke({ ReasoningCapabilities.builder() }, { ReasoningCapabilities.builder(bounds) })).efforts(Set.of(ReasoningEffort.NONE)).mayOmit(true)
            .summaries(false).protectedBlocks(blocks)
    }

    static RetentionBounds.Builder retentionBuilder(Duration minimum = Duration.ZERO, Duration maximum = Duration.ofMinutes(1),
                                                     Set<VerifiedErasure> erasures = Set.of(),
                                                     ConstructionEntryPoint entry = ConstructionEntryPoint.DEFAULT,
                                                 ConstructionBounds bounds = ConstructionBounds.PROFILE) {
        (entry.invoke({ RetentionBounds.builder() }, { RetentionBounds.builder(bounds) })).minimumLife(minimum).maximumRetention(maximum)
            .erasures(erasures)
    }

    static RetentionPolicy.Builder retentionPolicyBuilder(Map<RetentionMechanism, RetentionBounds> mechanisms) {
        RetentionPolicy.builder().mechanisms(mechanisms)
    }

    static ReceptionLimits.Builder receptionBuilder(Map fields = [:], Set<String> omitted = Set.of()) {
        def values = [
            headerCount: 100, headerBytes: 32_768, wireBytes: 131_072L, decodedBytes: 262_144L, records: 32, recordBytes: 4_096,
            jsonDepth: 8, observationBytes: 128, bodyIdle: Duration.ofSeconds(2)
        ] + fields
        def builder = ReceptionLimits.builder()
            .headerCount(values.headerCount).headerBytes(values.headerBytes)
            .wireBytes(values.wireBytes).decodedBytes(values.decodedBytes).records(values.records)
            .recordBytes(values.recordBytes).bodyIdle(values.bodyIdle)
        if (!omitted.contains('jsonDepth')) {
            builder.jsonDepth(values.jsonDepth)
        }
        if (!omitted.contains('observationBytes')) {
            builder.observationBytes(values.observationBytes)
        }
        builder
    }

    static ProtectedBlockConstraint.Builder protectedBlockBuilder(String path, ConstructionEntryPoint entry = ConstructionEntryPoint.DEFAULT,
                                                 ConstructionBounds bounds = ConstructionBounds.PROFILE) {
        (entry.invoke({ ProtectedBlockConstraint.builder() }, { ProtectedBlockConstraint.builder(bounds) })).kind(ProtectedBlockKind.THINKING)
            .position(new ProtocolBlockPosition(new ProtocolId('kite-protocol'), path)).required(true)
            .content(Preservation.AS_RECEIVED).signature(Preservation.AS_RECEIVED)
    }

    static CacheProfile cacheProfile(boolean batch, String domain) {
        cacheProfileBuilder(batch, domain).build()
    }

    static CacheProfile.Builder cacheProfileBuilder(boolean batch, String domain) {
        CacheProfile.builder()
            .mechanism(batch ? CacheMechanism.DISABLED_EXPLICIT : CacheMechanism.AUTOMATIC)
            .allowedUses(batch ? Set.of(CacheUse.DISABLED) : Set.of(CacheUse.REUSE))
            .domain(new CacheDomain(domain))
            .boundaries(batch ? Set.of() : Set.of(CacheBoundary.VERSION))
            .reuseControls(batch ? Set.of() : Set.of(CacheReuseControl.AUTOMATIC))
            .clearControls(batch ? Set.of(CacheClearControl.DISABLE_EXPLICIT) : Set.of())
    }

    static ResidencyPolicy.Builder residencyBuilder(OperationRoute route) {
        def regions = new RegionCoverage(Set.of(new RegionId('kite-region')), Residency.PINNED_REGION)
        ResidencyPolicy.builder().endpoint(ENDPOINT).processing(route.processing())
            .processingRegions(regions).retentionRegions(regions)
    }

    static ProcessingProfile processing(OperationRoute route, int edition) {
        processingBuilder(route, edition).build()
    }

    static ProcessingProfile.Builder processingBuilder(OperationRoute route, int edition) {
        def batch = route.delivery() == Delivery.BATCH
        def cache = cacheProfile(batch, batch ? 'batch-cache' : 'single-cache')
        def resources = ResourceConstraints.builder().limits([
            resourceLimit(kind: ResourceKind.INPUT, maximum: (batch ? 2_000L : 1_000L) * edition,
                unit: batch ? ResourceUnit.BYTES : ResourceUnit.TOKENS, scope: new CapabilityScope(route, Optional.empty()))
        ]).physical([]).build()
        ProcessingProfile.builder().id(route.processing()).cache(cache).resources(resources)
            .residency(residencyBuilder(route).build())
            .reconciliation(new Reconciliation(Duration.ofMinutes(edition),
                batch ? ReconciliationStart.BATCH_ACCEPTED_COMMIT : ReconciliationStart.SENT_COMMIT))
    }

    static RouteConstraints constraints(OperationRoute route, ProcessingProfile processing, int edition) {
        constraintsBuilder(route, processing, edition).build()
    }

    static RouteConstraints.Builder constraintsBuilder(OperationRoute route, ProcessingProfile processing, int edition) {
        def batch = route == BATCH
        def mechanism = batch ? RetentionMechanism.STORED_RESPONSE : RetentionMechanism.PROMPT_CACHE
        def maximumRetention = batch ? Duration.ofHours(edition) : Duration.ofMinutes(edition)
        def bounds = retentionBuilder(Duration.ZERO, maximumRetention).build()
        def builder = RouteConstraints.builder()
            .retention(retentionPolicyBuilder([(mechanism): bounds]).build())
            .transport(new TransportLimits((batch ? 16_384L : 8_192L) * edition,
                receptionBuilder(wireBytes: (batch ? 32_768L : 65_536L) * edition).build()))
            .cache(new RouteCacheRestrictions(processing.cache().allowedUses(), Set.of(processing.cache())))
        if (batch) {
            builder.batch(new BatchLimits(8 * edition, Duration.ofMinutes(15 * edition)))
        }
        builder
    }
}
