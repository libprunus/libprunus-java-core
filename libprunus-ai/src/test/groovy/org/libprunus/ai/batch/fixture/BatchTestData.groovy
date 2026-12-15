package org.libprunus.ai.batch.fixture

import static org.libprunus.ai.catalog.fixture.CatalogTestData.BATCH
import static org.libprunus.ai.catalog.fixture.CatalogTestData.entry
import static org.libprunus.ai.credential.fixture.FixtureWorkers.result
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.*
import static org.libprunus.ai.request.fixture.RequestTestData.generationBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.security.MessageDigest
import java.time.*
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Function
import java.util.function.LongSupplier
import org.libprunus.ai.admission.LargeResponsePermits
import org.libprunus.ai.admission.SendCapacityPool
import org.libprunus.ai.batch.*
import org.libprunus.ai.catalog.ModelCatalog
import org.libprunus.ai.catalog.RouteConstraints
import org.libprunus.ai.catalog.TransportLimits
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.client.fixture.ModelPeer
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.client.fixture.PeerRequest
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.client.fixture.PeerScript
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.credential.fixture.FixtureWorkers
import org.libprunus.ai.identity.*
import org.libprunus.ai.protocol.*
import org.libprunus.ai.protocol.fixture.BatchTestProtocol
import org.libprunus.ai.request.*
import org.libprunus.ai.routing.EndpointRegistration
import org.libprunus.ai.routing.FirstWriteFact
import org.libprunus.ai.routing.FirstWriteObservation
import org.libprunus.ai.routing.FirstWriteObserver
import org.libprunus.ai.routing.FirstWriteWatch
import org.libprunus.ai.wire.Header
import org.libprunus.ai.wire.HttpMethod
import org.libprunus.core.bytes.Bytes
import org.libprunus.core.credential.CredentialSource

final class BatchTestData implements AutoCloseable {
    static final Instant NOW = Instant.parse('2026-01-01T00:00:00Z')
    static final Duration WINDOW = Duration.ofSeconds(10)
    static final Duration RESULT_WINDOW = Duration.ofMinutes(15)
    static final String FILE = 'file-17'
    static final String REMOTE_BATCH = 'container-17'
    static final String RESULT = 'result-17'
    static final String ERROR = 'error-17'
    static final String VERSION = 'generation-17'
    static final String FIRST = 'north'
    static final String SECOND = 'south'
    static final String RESULT_PATH = '/results/' + RESULT
    static final String STATUS_PATH = '/status/' + REMOTE_BATCH
    static final String FIRST_LINE = '{"custom_id":"north","input":"Café 🪁"}'
    static final String SECOND_LINE = '{"custom_id":"south","input":"Café 🪁"}'
    static final Bytes FILE_BYTES = utf8(FIRST_LINE + '\n' + SECOND_LINE + '\n')

    static final String UPLOAD_BODY = '--fixture-boundary\r\nContent-Disposition: form-data; name="file"; filename="batch.jsonl"\r\n' +
        'Content-Type: application/jsonl\r\n\r\n' + FIRST_LINE + '\n' + SECOND_LINE + '\n\r\n--fixture-boundary--\r\n'

    final ConstructionBounds bounds
    final BatchProtocol protocol
    final ModelPeer peer
    final FirstByteRelay relay
    final ProtocolRegistration registration
    private final CallPolicy<?, ?> callPolicy
    private final CredentialSource credentials
    private final PeerScript script = new PeerScript()
    private final Map<String, Runnable> beforeReplies = new ConcurrentHashMap<>()
    private final EndpointRegistration endpointRegistration
    final MutableClock clock = new MutableClock()
    final BatchTestAuthority authority = new BatchTestAuthority(clock)
    private final List<ScheduledThreadPoolExecutor> schedulers = []
    private final List<ProtocolTransport> transport = []
    private final Map<ExchangeId, FirstWriteObserver> watches = new ConcurrentHashMap<>()

    private enum Wire { DIRECT, FIRST_BYTE_RELAY }

    BatchTestData(Map options = [:]) {
        this(options, Wire.DIRECT)
    }

    private BatchTestData(Map options, Wire wire) {
        bounds = options.getOrDefault('bounds', ConstructionBounds.PROFILE)
        protocol = options.protocol ?: new BatchTestProtocol(options.getOrDefault('pages', 3))
        callPolicy = options.callPolicy
        credentials = options.credentials
        peer = ModelPeer.onLoopback({ PeerRequest request ->
            beforeReplies.remove(routeKey(request.method(), request.path()))?.run()
            script.apply(request)
        } as Function<PeerRequest, PeerReply>)
        try {
            relay = switch (wire) {
                case Wire.DIRECT -> null
                case Wire.FIRST_BYTE_RELAY -> new FirstByteRelay(peer.origin())
            }
            try {
                def fields = [origin: (relay ?: peer).origin()]
                if (credentials != null) {
                    fields.credentialSource = new CredentialSourceId('batch-source')
                }
                endpointRegistration = registeredEndpoint(fields)
                registration = registered(model: options.getOrDefault('model', model()), endpoint: endpointRegistration)
            } catch (Throwable failure) {
                relay?.close()
                throw failure
            }
        } catch (Throwable failure) {
            peer.close()
            throw failure
        }
    }

    static BatchTestData withFirstByteRelay() {
        new BatchTestData([:], Wire.FIRST_BYTE_RELAY)
    }

    static modelWithUploadCap(long uploadCap) {
        def original = model()
        def batch = original.routes().get(BATCH)
        def changed = RouteConstraints.builder().retention(batch.retention()).cache(batch.cache())
            .batch(batch.batch().orElseThrow()).transport(new TransportLimits(uploadCap, batch.transport().reception())).build()
        model(routes: original.routes() + [(BATCH): changed])
    }

    Client open(boolean withProfile = true, ConstructionBounds configurationBounds = bounds,
                Optional<ProtocolTransport> suppliedTransport = Optional.empty()) {
        def provider = provider([PROTOCOL], { BatchTestProtocol.plan(it, withProfile ? protocol : null) })
        def protocols = ProtocolCompiler.compile([provider], [registration], bounds)
        def model = registration.model()
        def destination = registration.endpoint().destination()
        def catalog = ModelCatalog.assemble([(model.identity().key()): model.identity()],
            [entry(registration: model, destination: destination, adapter: ADAPTER)], bounds, protocols.namingLimits())
        def endpointBuilder = TransportConfiguration.Endpoint.builder(configurationBounds).registration(endpointRegistration)
            .receptionProfiles(model.routes().values().collect { it.transport().reception() })
        if (credentials != null) {
            endpointBuilder.credentials(credentials)
        }
        def endpoint = endpointBuilder.build()
        def capacity = SendCapacityPool.create(1)
        def permits = [
            thresholdBytes: { Long.MAX_VALUE },
            acquire: { window, cancellation -> throw new AssertionError('Unexpected large response') }
        ] as LargeResponsePermits
        def scheduler = new ScheduledThreadPoolExecutor(2)
        schedulers.add(scheduler)
        def builder = TransportConfiguration.builder(configurationBounds).endpoints([endpoint]).capacity(capacity)
            .largeResponsePermits(permits).utc(clock).monotonicTime(clock::nanoTime as LongSupplier)
            .scheduler(scheduler).firstWriteObservation({ exchange, observer ->
                assert watches.putIfAbsent(exchange, observer) == null
                Optional.of({ watches.remove(exchange, observer) } as FirstWriteWatch)
            } as FirstWriteObservation)
        if (callPolicy != null) {
            builder.callPolicy(callPolicy)
        }
        def configuration = builder.build()
        def sender = suppliedTransport.orElseGet {
            ServiceLoader.load(ProtocolTransportFactory).findFirst().orElseThrow().open(configuration)
        }
        transport.add(sender)
        new Client(BatchClient.open(new BatchAssembly(catalog, protocols, configuration, sender,
            authority, authority, clock, configurationBounds)), sender, capacity)
    }

    BatchOptions options(CancellationSignal signal = CancellationSignal.none()) {
        BatchOptions.builder().window(ControlledWindow.starting(WINDOW, clock::nanoTime as LongSupplier))
            .cancellation(signal).build()
    }

    BatchInput member(String id, Map overrides = [:]) {
        def route = RouteSelection.builder().model(overrides.getOrDefault('model', registration.model().identity()))
            .processing(BATCH.processing()).delivery(overrides.getOrDefault('delivery', Delivery.BATCH)).build()
        def instruction = new VersionedText(new InstructionVersion('fixture/instruction/1'), 'Café 🪁')
        def generation = [instruction: instruction] + overrides.getOrDefault('generation', [:])
        def request = CallRequest.builder().route(route).cache(CacheIntent.DISABLED)
            .input(generationBuilder(generation).build())
        if (overrides.partition != null) {
            request.partition(overrides.partition)
        }
        if (overrides.notAfter != null) {
            request.notAfter(overrides.notAfter)
        }
        new BatchInput(new CustomId(id), request.build())
    }

    BatchPreparation preparation(List<BatchInput> members = [member(FIRST), member(SECOND)], String key = '17') {
        BatchPreparation.builder(bounds).id(new BatchId('batch-' + key)).stage(new BatchStageId('upload-' + key))
            .members(members).build()
    }

    BatchManifest manifest(String key = '17', Optional<Instant> deadline = Optional.empty()) {
        def facts = [FIRST, SECOND].withIndex().collect { name, index ->
            new BatchManifest.MemberFacts(new BatchMember(new CustomId(name), index),
                new BatchProtocol.MemberDecoding(new AnswerFormat.Text(), 1), deadline)
        }
        BatchManifest.freeze(new BatchId('batch-' + key), digest(FILE_BYTES), facts, 8, BATCH)
    }

    OriginalBatchStage stage(BatchManifest manifest, BatchStageKind kind, String id) {
        new OriginalBatchStage(new BatchStageId(id), registration.model().identity(), registration.endpoint().destination(),
            BATCH, manifest.digest(), kind)
    }

    static OriginalBatchStage stageVariant(OriginalBatchStage original, Map changes) {
        new OriginalBatchStage(changes.getOrDefault('stage', original.stage()),
            changes.getOrDefault('model', original.model()), changes.getOrDefault('destination', original.destination()),
            changes.getOrDefault('route', original.route()), changes.getOrDefault('digest', original.manifestDigest()),
            changes.getOrDefault('kind', original.kind()))
    }

    static UploadedFile fileVariant(UploadedFile original, Map changes) {
        new UploadedFile(changes.getOrDefault('id', original.id()), changes.getOrDefault('upload', original.upload()),
            original.fileDigest(), changes.getOrDefault('target', original.cleanupTarget()),
            changes.getOrDefault('proof', original.submissionProof()), changes.getOrDefault('manifest', original.manifest()),
            original.notAfter())
    }

    static AcceptedBatch acceptanceVariant(AcceptedBatch original, Map changes) {
        new AcceptedBatch(changes.getOrDefault('id', original.id()), changes.getOrDefault('creation', original.creation()),
            changes.getOrDefault('manifest', original.manifest()), changes.getOrDefault('timing', original.timing()))
    }

    FrozenBatchStage.Upload uploadStage(String key = '17', Optional<Instant> deadline = Optional.empty()) {
        def manifest = manifest(key, deadline)
        def original = stage(manifest, BatchStageKind.UPLOAD, 'upload-' + key)
        def request = BatchTestProtocol.request(HttpMethod.POST, '/upload', UPLOAD_BODY,
            [Header.builder().name('Content-Type').value('multipart/form-data; boundary=fixture-boundary').build()])
        def facts = new OriginalBatchStage.UploadFacts(manifest, digest(request.body()), digest(FILE_BYTES))
        new FrozenBatchStage.Upload(new BatchStageFields(original, facts, request))
    }

    static BatchAttempt originalAttempt(FrozenBatchStage stage, String exchange = 'original-exchange') {
        def fields = stage.fields()
        def upload = stage instanceof FrozenBatchStage.FileCreation ? Optional.of(stage.file()) : Optional.empty()
        batchAttempt(original: fields.original(), exchange: new ExchangeId(exchange),
            frozenDigest: digest(fields.request().body()), batch: fields.manifest().id(), originalUpload: upload)
    }

    static BatchAttempt changedAttempt(BatchAttempt attempt, Map overrides) {
        batchAttempt([original: attempt.original(), exchange: attempt.exchange(), frozenDigest: attempt.frozenDigest(),
            batch: attempt.batch(), originalUpload: attempt.originalUpload()] + overrides)
    }

    private static BatchAttempt batchAttempt(Map fields) {
        new BatchAttempt(fields.original, fields.exchange, fields.frozenDigest, fields.batch, fields.originalUpload)
    }

    UploadedFile file(String key = '17', Optional<Instant> deadline = Optional.empty(),
                      ObjectLocator locator = new ObjectLocator.Versioned(new ObjectVersion(VERSION))) {
        def original = uploadStage(key, deadline).fields().original()
        def proof = new UploadSubmissionProof(original, new ExchangeId('exchange-' + key), utf8('proof-' + key))
        new UploadedFile(new RemoteFileId(FILE), original, digest(FILE_BYTES),
            object(original, BatchObjectKind.INPUT, FILE, locator), proof, manifest(key, deadline), deadline)
    }

    FrozenBatchStage.FileCreation creationStage(String key = '17', String stageId = 'create-17') {
        def upload = file(key)
        def manifest = upload.manifest()
        def original = stage(manifest, BatchStageKind.FILE_CREATION, stageId)
        def request = protocol.encodeCreation(upload.id())
        def binding = new OriginalBatchStage.UploadBinding(upload.upload().stage(), upload.id(), upload.fileDigest())
        def facts = new OriginalBatchStage.CreationFacts(manifest, digest(request.body()), binding)
        new FrozenBatchStage.FileCreation(new BatchStageFields(original, facts, request), upload)
    }

    AcceptedBatch accepted(String key = '17') {
        def creation = creationStage(key).fields()
        def remote = new RemoteBatchId(REMOTE_BATCH)
        def recorded = authority.recordAccepted(new BatchAcceptance(creation.original(), remote, RESULT_WINDOW))
        new AcceptedBatch(remote, creation.original(), creation.manifest(), recorded.timing())
    }

    BatchObject object(OriginalBatchStage original, BatchObjectKind kind, String id, String version = VERSION) {
        object(original, kind, id, new ObjectLocator.Versioned(new ObjectVersion(version)))
    }

    BatchObject object(OriginalBatchStage original, BatchObjectKind kind, String id, ObjectLocator locator) {
        new BatchObject(original, kind, id, locator, bounds)
    }

    BatchRead read(AcceptedBatch batch, Map overrides = [:]) {
        def object = overrides.getOrDefault('object', object(batch.creation(), BatchObjectKind.RESULT, RESULT))
        def checkpoint = overrides.containsKey('checkpoint') ? overrides.checkpoint : beginning(object)
        def reservation = overrides.getOrDefault('reservation', reserve('17'))
        BatchRead.builder().batch(batch).object(object).checkpoint(checkpoint).reserved(reservation)
            .resultDeadline(overrides.getOrDefault('deadline', batch.timing().resultDeadline())).build()
    }

    static ReadCheckpoint beginning(BatchObject object) {
        new ReadCheckpoint(object, 0L, digest(utf8('')))
    }

    static ReadReservation reserve(String key, long bytes = 1024, int records = 8) {
        ReadReservation.builder().attempt(new ReadAttemptId('attempt-' + key)).permit(new ReadPermitId('permit-' + key))
            .fence(new ReadFenceId('fence-' + key)).limit(new RetrievalLimit(bytes, records)).build()
    }

    BatchProtocol.ExactObject exact(String id = RESULT, String version = VERSION) {
        new BatchProtocol.ExactObject(new RemoteFileId(id), new BatchProtocol.Locator.Versioned(version, bounds))
    }

    BatchProtocol.SubmissionMatch match(BatchAttempt original, String fileId = FILE) {
        def stage = original.original()
        def identity = new BatchProtocol.SubmissionIdentity(stage.stage(), original.exchange(),
            new BatchProtocol.Origin(stage.destination(), BATCH), stage.manifestDigest())
        def accepted = stage.kind() == BatchStageKind.UPLOAD ?
            new BatchProtocol.AcceptedObject.File(new RemoteFileId(fileId), stage.lookupFacts().orElseThrow().fileDigest(),
                exact(fileId), utf8('proof-17')) :
            new BatchProtocol.AcceptedObject.Container(new RemoteBatchId(REMOTE_BATCH), original.originalUpload().orElseThrow().id())
        new BatchProtocol.SubmissionMatch(identity, accepted)
    }

    BatchProtocol.WriteResponse.Accepted accept(BatchProtocol.OriginalWrite original) {
        def accepted = switch (original) {
            case BatchProtocol.OriginalWrite.Upload -> new BatchProtocol.AcceptedObject.File(
                new RemoteFileId(FILE), original.fileDigest(), exact(FILE), utf8('proof-17'))
            case BatchProtocol.OriginalWrite.Creation -> new BatchProtocol.AcceptedObject.Container(
                new RemoteBatchId(REMOTE_BATCH), original.input())
            default -> throw new AssertionError(original.class)
        }
        new BatchProtocol.WriteResponse.Accepted(new BatchProtocol.SubmissionMatch(original.identity(), accepted))
    }

    void acceptWrite(String path, String replyKey = 'accepted') {
        protocol.writes.put(replyKey, { original, head ->
            accept(original)
        })
        enqueue(PeerRoute.post(path), PeerReply.json(BatchTestProtocol.response(replyKey)))
    }

    void enqueue(PeerRoute route, PeerReply reply) {
        script.on(route, reply)
    }

    void beforeReply(PeerRoute route, Runnable action) {
        beforeReplies.put(routeKey(route.method().name(), route.path()), action)
    }

    private static String routeKey(String method, String path) {
        method + ' ' + path
    }

    void proveFirstWrite(BatchAttempt attempt) {
        def observer = watches.get(attempt.exchange())
        assert observer != null
        observer.written(new FirstWriteFact(attempt.exchange(), attempt.original().destination(), clock.instant()))
    }

    static PeerReply ndjsonChunks(String body) {
        PeerReply.chunks('application/x-ndjson', [utf8(body)])
    }

    static Bytes digest(Bytes bytes) {
        Bytes.copyOf(MessageDigest.getInstance('SHA-256').digest(bytes.toArray()))
    }

    static String row(String id, String outcome = 'answer') {
        '{"custom_id":"' + id + '","outcome":"' + outcome + '"}\n'
    }

    // The HTTP client completes an exchange before it returns the connection to the pool, so a
    // following request can lease a second connection unless the pool is seen idle first.
    static void awaitIdleConnection(Client client) {
        def manager = client.transport().assembly.clients[0].manager
        long deadline = System.nanoTime() + ClientWindow.WAIT.toNanos()
        while (manager.totalStats.leased != 0 || manager.totalStats.available != 1) {
            if (System.nanoTime() - deadline >= 0) {
                throw new TimeoutException('Timed out waiting for the first connection to return to the pool')
            }
            Thread.yield()
        }
    }

    static void closeSender(Client client) {
        closeTransport(client.transport())
    }

    private static void closeTransport(ProtocolTransport sender) {
        FixtureWorkers.usingWorkers { workers ->
            result(workers.start('close batch sender', {
                sender.close()
                null
            } as Callable))
        }
    }

    @Override
    void close() {
        try {
            def failures = []
            transport.reverseEach { sender ->
                try {
                    closeTransport(sender)
                } catch (Throwable failure) {
                    failures.add(failure)
                }
            }
            assert failures.empty: failures*.class*.simpleName
            assert watches.isEmpty(): watches.keySet()*.text()
        } finally {
            try {
                try {
                    relay?.close()
                } finally {
                    peer.close()
                }
                script.requireNoUnscripted()
            } finally {
                schedulers.each { it.shutdownNow() }
                def unterminated = schedulers.findIndexValues {
                    !it.awaitTermination(ClientWindow.WAIT.toNanos(), TimeUnit.NANOSECONDS)
                }
                assert unterminated.empty: "Batch sender schedulers did not terminate at indices ${unterminated}"
            }
        }
    }

    record Client(BatchClient batch, ProtocolTransport transport, SendCapacityPool capacity) {}

    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> time = new AtomicReference<>(NOW)
        private final AtomicLong monotonic = new AtomicLong()

        @Override
        ZoneId getZone() { ZoneOffset.UTC }

        @Override
        Clock withZone(ZoneId zone) { Clock.fixed(instant(), zone) }

        @Override
        Instant instant() { time.get() }

        long nanoTime() { monotonic.get() }

        void advance(Duration duration) {
            time.updateAndGet { it.plus(duration) }
            monotonic.addAndGet(duration.toNanos())
        }
    }
}
