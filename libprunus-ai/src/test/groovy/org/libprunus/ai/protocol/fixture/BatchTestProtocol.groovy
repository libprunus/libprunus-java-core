package org.libprunus.ai.protocol.fixture

import static org.libprunus.ai.catalog.fixture.CatalogTestData.BATCH
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.ADAPTER
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.routeSupportBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.Function
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.*
import org.libprunus.ai.outcome.*
import org.libprunus.ai.protocol.*
import org.libprunus.ai.protocol.fixture.ProtocolTestData.ReadingFactory
import org.libprunus.ai.usage.UsageNormalizer
import org.libprunus.ai.wire.*
import org.libprunus.core.bytes.Bytes

final class BatchTestProtocol implements BatchProtocol.Disposal {
    static final Set<AdmissionOperation> FILE_WRITES = Set.of(AdmissionOperation.UPLOAD, AdmissionOperation.FILE_CREATION)
    private static final Bytes UPLOAD_PART_HEADERS = utf8('Content-Disposition: form-data; name="file"; filename="batch.jsonl"\r\n' +
        'Content-Type: application/jsonl\r\n\r\n')
    private final int pages
    final Map<String, Closure<WriteResponse>> writes = [:]
    final Map<String, Closure<LookupPage>> lookups = [:]
    final Map<String, StatusResponse> statuses = [:]
    final Map<String, CallOutcome> outcomes = [:]
    final List<CustomId> memberDecodes = new CopyOnWriteArrayList<>()
    final List<LookupRequest> lookupRequests = new CopyOnWriteArrayList<>()
    final List<String> boundaries = new CopyOnWriteArrayList<>()
    final List<Integer> memberBudgets = new CopyOnWriteArrayList<>()
    String uploadPayloadSuffix = ''
    volatile Runnable onDecode = {}
    volatile ExactObject resultIdentity

    BatchTestProtocol(int pages = 3) {
        this.pages = pages
    }

    static ProtocolPlan plan(ProtocolRegistration registration, BatchProtocol profile,
                             Set<AdmissionOperation> operations = FILE_WRITES,
                             OperationRoute profileRoute = BATCH, Map decoders = [:]) {
        def builder = ProtocolPlan.builder(registration, ADAPTER).toolNameLimit(64).batchOperations(operations)
        registration.model().routes().each { route, facts ->
            builder.projection(route, new FixtureProjection(Set.of()))
                .decoder(route, decoders.getOrDefault(route, new ReadingFactory()))
                .routeSupport(route, routeSupportBuilder(cache: facts.cache()).build())
        }
        if (profile != null) {
            builder.batchProtocol(profileRoute, profile)
        }
        builder.build()
    }

    @Override
    int maximumLookupPages() {
        pages
    }

    @Override
    BlockEncoding encodeMember(CustomId id, ProtocolPlan.ProjectedRequest request, int budget) {
        memberBudgets.add(budget)
        BatchMemberWriter.encode(id, request, budget)
    }

    @Override
    UploadFraming uploadFraming(String boundary) {
        boundaries.add(boundary)
        def target = request(HttpMethod.POST, '/upload', '',
            [Header.builder().name('Content-Type').value("multipart/form-data; boundary=${boundary}".toString()).build()])
        def trailingPayload = uploadPayloadSuffix.isEmpty() ? Optional.empty() : Optional.of(utf8(uploadPayloadSuffix))
        new UploadFraming(target, UPLOAD_PART_HEADERS, trailingPayload)
    }

    @Override
    FrozenRequest encodeCreation(RemoteFileId file) {
        request(HttpMethod.POST, '/create', '{"file":"' + file.text() + '"}')
    }

    @Override
    FrozenRequest encodeLookup(LookupRequest lookup) {
        lookupRequests.add(lookup)
        def page = lookup.cursor().map { text(it) }.orElse('1')
        request(HttpMethod.GET, '/lookup/' + page)
    }

    @Override
    FrozenRequest encodeStatus(RemoteBatchId batch) {
        request(HttpMethod.GET, '/status/' + batch.text())
    }

    @Override
    FrozenRequest encodeRead(ExactObject object, Optional<Bytes> cursor) {
        def segment = java.net.URLEncoder.encode(object.id().text(), java.nio.charset.StandardCharsets.UTF_8).replace('+', '%20')
        request(HttpMethod.GET, '/results/' + segment)
    }

    @Override
    FrozenRequest encodeCleanup(ExactObject object) {
        request(HttpMethod.DELETE, '/delete/' + object.id().text() + '/' + object.locator().version())
    }

    @Override
    Optional<ExactObject> verifiedAbsent(TransportExchange.ResponseHead head, Bytes evidence) {
        def reply = text(evidence) =~ /\{"absent":"([^"]+)","generation":"([^"]+)"\}/
        if (head.status() != 200 || !reply.matches()) {
            return Optional.empty()
        }
        Optional.of(new ExactObject(new RemoteFileId(reply.group(1)),
            new Locator.Versioned(reply.group(2), ConstructionBounds.PROFILE)))
    }

    @Override
    WriteResponse classifyWrite(OriginalWrite original, TransportExchange.ResponseHead head, Bytes response) {
        def script = writes.get(token(response))
        script == null ? new WriteResponse.Uncertain(TransportEvidence.builder()
            .problems(Set.of(ObservationProblem.RESPONSE_INVALID)).build()) : script.call(original, head)
    }

    @Override
    LookupPage decodeLookup(TransportExchange.ResponseHead head, Bytes response) {
        lookups.get(token(response)).call()
    }

    @Override
    StatusResponse decodeStatus(TransportExchange.ResponseHead head, Bytes response) {
        statuses.get(token(response))
    }

    @Override
    ResultDecoder openResults(TransportExchange.ResponseHead head, ExactObject requested,
                              Function<CustomId, Optional<MemberDecoding>> members) {
        [
            verifiedObject: { Optional.ofNullable(resultIdentity) },
            decode: { Bytes line ->
                def row = text(line) =~ /\{"custom_id":"([^"]+)","outcome":"([^"]+)"\}/
                if (!row.matches()) {
                    return Optional.empty()
                }
                def id = new CustomId(row.group(1))
                if (members.apply(id).isEmpty()) {
                    return Optional.empty()
                }
                memberDecodes.add(id)
                onDecode.run()
                Optional.ofNullable(outcomes.get(row.group(2))).map { new MemberResult(id, it) }
            },
            continuation: { Optional.empty() }
        ] as ResultDecoder
    }

    static FrozenRequest request(HttpMethod method, String path, String body = '', List<Header> fields = []) {
        FrozenRequest.builder(ConstructionBounds.PROFILE).method(method).path(path).headers(fields).body(utf8(body)).build()
    }

    static String text(Bytes value) {
        new String(value.toArray(), java.nio.charset.StandardCharsets.UTF_8)
    }

    static String response(String token) {
        '{"fixture":"' + token + '"}'
    }

    private static String token(Bytes body) {
        def response = text(body) =~ /\{"fixture":"([^"]+)"\}/
        response.matches() ? response.group(1) : ''
    }

    static CallOutcome.Refused hardRefusal() {
        new CallOutcome.Refused(RefusalReason.PERMISSION,
            nonexecution(TransportEvidence.builder().status(403).build()))
    }

    static CallOutcome.TurnedAway temporaryRefusal(RetryAfter delay) {
        new CallOutcome.TurnedAway(delay,
            nonexecution(TransportEvidence.builder().status(429).retryAfter(delay).build()))
    }

    private static Observation nonexecution(TransportEvidence evidence) {
        Observation.builder().processing(new ObservedProcessing.Unverified())
            .usage(UsageNormalizer.builder().inputPartition(UsageNormalizer.InputPartition.UNVERIFIED)
                .writeContainer(UsageNormalizer.WriteContainer.ABSENT).build()).transport(evidence).build()
    }
}
