package org.libprunus.ai.openai.batches

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.BATCH_ROUTE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.DESTINATION
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.MEMBER_RESPONSE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.MODEL
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.registration
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.generation
import static org.libprunus.ai.openai.responses.fixture.ResponsesRegistration.REMOTE_MODEL

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.time.Instant
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.batch.BatchAcceptedObject
import org.libprunus.ai.batch.BatchInput
import org.libprunus.ai.batch.BatchPreparation
import org.libprunus.ai.batch.BatchPreparing
import org.libprunus.ai.batch.BatchRead
import org.libprunus.ai.batch.BatchRetrieval
import org.libprunus.ai.batch.BatchStatus
import org.libprunus.ai.batch.BatchSubmission
import org.libprunus.ai.batch.ReadAttemptId
import org.libprunus.ai.batch.ReadCheckpoint
import org.libprunus.ai.batch.ReadFenceId
import org.libprunus.ai.batch.ReadPermitId
import org.libprunus.ai.batch.ReadReservation
import org.libprunus.ai.batch.RetrievalLimit
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.identity.BatchId
import org.libprunus.ai.identity.BatchStageId
import org.libprunus.ai.identity.CustomId
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.DescriptorId
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.ModelIdentity
import org.libprunus.ai.identity.ModelKey
import org.libprunus.ai.identity.ModelRevision
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.identity.RemoteBatchId
import org.libprunus.ai.identity.RemoteFileId
import org.libprunus.ai.openai.batches.fixture.FilesAndBatchesReplies
import org.libprunus.ai.openai.batches.fixture.FilesAndBatchesReplies.BatchProgress
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.openai.registration.fixture.FileBatchHarness
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.outcome.ReceivedHeaders
import org.libprunus.ai.protocol.BatchProtocol
import org.libprunus.ai.protocol.BatchProtocol.AcceptedObject
import org.libprunus.ai.protocol.BatchProtocol.ExactObject
import org.libprunus.ai.protocol.BatchProtocol.Locator
import org.libprunus.ai.protocol.BatchProtocol.MemberDecoding
import org.libprunus.ai.protocol.BatchProtocol.OriginalWrite
import org.libprunus.ai.protocol.BatchProtocol.StatusResponse
import org.libprunus.ai.protocol.BatchProtocol.WriteResponse
import org.libprunus.ai.protocol.BlockEncoding
import org.libprunus.ai.protocol.ProtocolCompiler
import org.libprunus.ai.protocol.TransportExchange.ResponseHead
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.request.CacheIntent
import org.libprunus.ai.request.CallRequest
import org.libprunus.ai.request.RouteSelection
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class OpenAiFileBatchIntegrationSpec extends Specification {
    private static final ExchangeId EXCHANGE = new ExchangeId('exchange')
    private static final Bytes DIGEST = Bytes.copyOf(new byte[32])
    private static final BatchProtocol.SubmissionIdentity IDENTITY = new BatchProtocol.SubmissionIdentity(
        new BatchStageId('stage'), EXCHANGE, new BatchProtocol.Origin(DESTINATION, BATCH_ROUTE), DIGEST)
    private static final BatchProgress VALIDATING = new BatchProgress.Validating()

    private final plan = ProtocolCompiler.compile([OpenAi.protocols()], [registration(BATCH_ROUTE, Optional.empty())], PROFILE)
        .plans().first()
    private final BatchProtocol protocol = plan.batchProtocol(BATCH_ROUTE).orElseThrow()

    def 'encodes each projected request as one compact Responses member line without a line feed or stream flag'() {
        given:
        def projected = plan.projectRequest(BATCH_ROUTE, request(BATCH_ROUTE))

        when:
        def encoded = protocol.encodeMember(new CustomId('leaf'), projected, 8192)

        then:
        def line = new String((encoded as BlockEncoding.Written).bytes().toArray(), UTF_8)
        def parsed = new JsonSlurper().parseText(line)
        verifyAll {
            !line.contains('\n')
            parsed.keySet() as List == ['custom_id', 'method', 'url', 'body']
            parsed.custom_id == 'leaf'
            parsed.method == 'POST'
            parsed.url == '/v1/responses'
            parsed.body.model == MODEL
            parsed.body.max_output_tokens == 48
            !parsed.body.containsKey('stream')
        }
    }

    def 'withholds a member whose line cannot fit the member budget'() {
        given:
        def projected = plan.projectRequest(BATCH_ROUTE, request(BATCH_ROUTE))

        when:
        def encoded = protocol.encodeMember(new CustomId('leaf'), projected, 40)

        then:
        encoded == BlockEncoding.Problem.TOO_LARGE
    }

    def 'projects no member for another route or model than the registered batch route'() {
        when:
        plan.projectRequest(BATCH_ROUTE, request(route))

        then:
        thrown(IllegalArgumentException)

        where:
        route << [new OperationRoute(Operation.GENERATE, Delivery.BATCH, new ProcessingId('other')),
                  new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('selected'))]
    }

    def 'frames the upload and creation exactly as the Files and batch endpoints expect'() {
        when:
        def framing = protocol.uploadFraming('b-cafe')
        def creation = protocol.encodeCreation(new RemoteFileId('file-leaf'))

        then:
        verifyAll {
            framing.target().path() == '/v1/files'
            framing.target().headers()*.value() == ['multipart/form-data; boundary=b-cafe']
            creation.path() == '/v1/batches'
            new JsonSlurper().parse(creation.body().toArray()) ==
                [input_file_id: 'file-leaf', endpoint: '/v1/responses', completion_window: '24h']
        }
    }

    def 'accepts an upload reply bound to the original identity and frozen file digest'() {
        given:
        def reply = FileBatchClientFlow.bodyOf(FilesAndBatchesReplies.fileObject('file-leaf'))

        when:
        def response = protocol.classifyWrite(new OriginalWrite.Upload(IDENTITY, DIGEST), head(200), reply)

        then:
        def match = (response as WriteResponse.Accepted).match()
        verifyAll {
            match.original() == IDENTITY
            match.object() == new AcceptedObject.File(new RemoteFileId('file-leaf'), DIGEST,
                new ExactObject(new RemoteFileId('file-leaf'), new Locator.Immutable()), reply)
        }
    }

    def 'treats a lost or unmatched write reply as uncertain instead of accepting it'() {
        when:
        def response = protocol.classifyWrite(new OriginalWrite.Creation(IDENTITY, new RemoteFileId('file-leaf')),
            head(status), body)

        then:
        verifyAll {
            response instanceof WriteResponse.Uncertain
            !(response instanceof WriteResponse.Accepted)
        }

        where:
        status | body
        200    | FileBatchClientFlow.bodyOf(FileBatchClientFlow.batchObject(VALIDATING, 'file-stem'))
        200    | bytes('{}')
        502    | FileBatchClientFlow.bodyOf(FileBatchClientFlow.batchObject(VALIDATING))
    }

    def 'offers no lookup because no reply can prove an original submission'() {
        when:
        protocol.encodeLookup(new BatchProtocol.LookupRequest(new BatchStageId('stage'), Optional.of(EXCHANGE),
            AdmissionOperation.UPLOAD, Optional.empty()))

        then:
        thrown(UnsupportedOperationException)
        protocol.maximumLookupPages() == 1
    }

    def 'reads pending status, distrusts a completed batch without files and releases the named result and error files'() {
        when:
        def status = protocol.decodeStatus(head(200), FileBatchClientFlow.bodyOf(FileBatchClientFlow.batchObject(progress)))

        then:
        status == expected

        where:
        progress                                                                  || expected
        new BatchProgress.InProgress()                                            || new StatusResponse.Pending(new RemoteBatchId('batch-leaf'), new RemoteFileId('file-leaf'))
        new BatchProgress.Completed(Optional.empty(), Optional.empty())           || new StatusResponse.Unavailable()
        new BatchProgress.Completed(Optional.of('result'), Optional.of('errors')) || new StatusResponse.Ready(
            new RemoteBatchId('batch-leaf'), new RemoteFileId('file-leaf'),
            Optional.of(new ExactObject(new RemoteFileId('result'), new Locator.Immutable())),
            Optional.of(new ExactObject(new RemoteFileId('errors'), new Locator.Immutable())))
    }

    def 'encodes the result read by immutable ID as a bodyless content request'() {
        when:
        def request = protocol.encodeRead(new ExactObject(new RemoteFileId('result'), new Locator.Immutable()),
            Optional.empty())

        then:
        verifyAll {
            request.method().name() == 'GET'
            request.path() == '/v1/files/result/content'
            request.body().size() == 0
        }
    }

    def 'refuses a continuation or versioned location for a result read'() {
        when:
        def request = protocol.encodeRead(new ExactObject(new RemoteFileId('result'), locator), cursor)

        then:
        thrown(IllegalArgumentException)
        request == null

        where:
        locator                                      | cursor
        new Locator.Immutable()                      | Optional.of(bytes('next'))
        new Locator.Versioned('generation', PROFILE) | Optional.empty()
    }

    def 'verifies the result object only for a successful read of the requested immutable file'() {
        given:
        def original = new ExactObject(new RemoteFileId('result'), locator)

        when:
        def decoder = protocol.openResults(head(status), original, { id -> Optional.empty() })

        then:
        decoder.verifiedObject() == (verified ? Optional.of(original) : Optional.empty())
        decoder.continuation().empty

        where:
        status | locator                                       || verified
        200    | new Locator.Immutable()                       || true
        404    | new Locator.Immutable()                       || false
        200    | new Locator.Versioned('generation', PROFILE) || false
    }

    def 'ignores a row for a member the manifest does not hold and answers the row of a held member'() {
        given:
        def decoding = new MemberDecoding(new AnswerFormat.Text(), 16)
        def original = new ExactObject(new RemoteFileId('result'), new Locator.Immutable())
        def decoder = protocol.openResults(head(200), original, { id ->
            id == new CustomId('leaf') ? Optional.of(decoding) : Optional.empty()
        })

        when:
        def unknown = decoder.decode(bytes(new String(MEMBER_RESPONSE.toArray(), UTF_8).replace('"leaf"', '"other"')))
        def held = decoder.decode(MEMBER_RESPONSE)
        def foreignModel = decoder.decode(bytes(new String(MEMBER_RESPONSE.toArray(), UTF_8)
            .replace('"model":"' + REMOTE_MODEL + '"', '"model":"other"')))

        then:
        verifyAll {
            unknown.empty
            held.orElseThrow().id() == new CustomId('leaf')
            held.orElseThrow().outcome() instanceof CallOutcome.Answered
            held.orElseThrow().outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text('Green'))
            held.orElseThrow().outcome().evidence().transport().status() == Optional.of(200)
            foreignModel.empty
        }
    }

    def 'the decoder for a held member produces no answer from a nonterminal or mismatched envelope'() {
        given:
        def decoding = new MemberDecoding(new AnswerFormat.Text(), 16)
        def original = new ExactObject(new RemoteFileId('result'), new Locator.Immutable())
        def decoder = protocol.openResults(head(200), original, { id ->
            id == new CustomId('leaf') ? Optional.of(decoding) : Optional.empty()
        })
        def row = new JsonSlurper().parse(MEMBER_RESPONSE.toArray()) as Map
        row.response.body += changes

        when:
        def answer = decoder.decode(bytes(JsonOutput.toJson(row)))

        then:
        answer.empty

        where:
        changes << [
            [status: 'in_progress'],
            [status: 'extension_status'],
            [object: 'response.input_tokens'],
            [error: [message: 'Member failed']]]
    }

    def 'uploads the ordered LF-terminated member lines as one multipart file and keeps the original write'() {
        given:
        def harness = new FileBatchHarness()
        def members = [FileBatchClientFlow.member(harness, 'first'), FileBatchClientFlow.member(harness, 'second')]
        def prepared = FileBatchClientFlow.prepareUpload(harness, members)
        harness.script().on(PeerRoute.post('/v1/files'), FilesAndBatchesReplies.fileObject('file-leaf'))

        when:
        def result = harness.client().upload(prepared.stage(), harness.options())

        then:
        def request = harness.peer().requests().first()
        def lines = request.bodyText().readLines().findAll { it.startsWith('{') }
        verifyAll {
            result.outcome() instanceof BatchSubmission.Accepted
            result.outcome().object() instanceof BatchAcceptedObject.File
            harness.peer().requests().size() == 1
            request.path() == '/v1/files'
            request.bodyText().contains('name="purpose"')
            request.bodyText().contains('filename="input.jsonl"')
            lines.collect { new JsonSlurper().parseText(it).custom_id } == ['first', 'second']
            harness.authority().committedWrites().size() == 1
        }

        cleanup:
        harness?.close()
    }

    def 'creates the batch from the accepted input file and classifies a lost, refused or turned-away write reply'() {
        given:
        def harness = new FileBatchHarness()
        def file = FileBatchClientFlow.uploaded(harness)

        when:
        def result = FileBatchClientFlow.create(harness, file, reply)

        then:
        verifyAll {
            expected.isInstance(result.outcome())
            harness.peer().requests()*.path() == ['/v1/files', '/v1/batches']
            harness.authority().committedWrites().size() == 2
        }

        cleanup:
        harness?.close()

        where:
        reply                                                                            || expected
        FileBatchClientFlow.batchObject(VALIDATING)                                          || BatchSubmission.Accepted
        PeerReply.drop()                                                                     || BatchSubmission.Uncertain
        PeerReply.status(403, '{}')                                                          || BatchSubmission.Refused
        PeerReply.sized(429, ['Content-Type': ['application/json'], 'Retry-After': ['3']], Bytes.copyOf('{}'.getBytes(UTF_8)))                     || BatchSubmission.TurnedAway
        PeerReply.status(429, '{}')                                                          || BatchSubmission.TurnedAway
        PeerReply.status(502, '{}')                                                          || BatchSubmission.Uncertain
    }

    def 'reads pending then ready status and the member rows of the named result file as answered outcomes'() {
        given:
        def harness = new FileBatchHarness()
        def batch = FileBatchClientFlow.accepted(harness)
        harness.script().on(PeerRoute.get('/v1/batches/batch-leaf'), FileBatchClientFlow.batchObject(VALIDATING))
        harness.script().on(PeerRoute.get('/v1/batches/batch-leaf'),
            FileBatchClientFlow.batchObject(new BatchProgress.Completed(Optional.of('result'), Optional.empty())))
        harness.script().on(PeerRoute.get('/v1/files/result/content'),
            PeerReply.ndjson(new String(MEMBER_RESPONSE.toArray(), UTF_8) + '\n'))

        when:
        def pending = harness.client().status(batch, harness.options())
        def ready = harness.client().status(batch, harness.options())
        def object = (ready as BatchStatus.Ready).objects().first()
        def reservation = ReadReservation.builder().attempt(new ReadAttemptId('attempt')).permit(new ReadPermitId('permit'))
            .fence(new ReadFenceId('fence')).limit(new RetrievalLimit(65536L, 12)).build()
        def retrieved = harness.client().retrieve(BatchRead.builder().batch(batch).object(object)
            .checkpoint(ReadCheckpoint.beginning(object)).reserved(reservation)
            .resultDeadline(batch.timing().resultDeadline()).build(), harness.options())

        then:
        def members = (retrieved as BatchRetrieval.Ended).page().members()
        verifyAll {
            pending instanceof BatchStatus.Pending
            object.id() == 'result'
            members*.id() == [new CustomId('leaf')]
            members.first().outcome() instanceof CallOutcome.Answered
            members.first().outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text('Green'))
        }

        cleanup:
        harness?.close()
    }

    def 'writes nothing when assembly fails for a member that names another model'() {
        given:
        def harness = new FileBatchHarness()
        def foreign = new BatchInput(new CustomId('leaf'), CallRequest.builder()
            .route(RouteSelection.builder().model(new ModelIdentity(new ModelKey('other'), new ModelRevision('current'),
                new DescriptorId('edition'))).delivery(Delivery.BATCH).processing(BATCH_ROUTE.processing()).build())
            .cache(CacheIntent.DISABLED).input(generation()).build())

        when:
        def prepared = harness.client().prepare(BatchPreparation.builder().id(new BatchId('batch'))
            .stage(new BatchStageId('upload')).members([foreign]).build())

        then:
        verifyAll {
            prepared instanceof BatchPreparing.Refused
            harness.peer().requests().empty
            harness.authority().committedWrites().empty
        }

        cleanup:
        harness?.close()
    }

    private static CallRequest request(OperationRoute route) {
        def selection = RouteSelection.builder().model(ProtocolCompiler.compile([OpenAi.protocols()],
            [registration(BATCH_ROUTE, Optional.empty())], PROFILE).plans().first().model().identity())
            .delivery(route.delivery()).processing(route.processing()).build()
        CallRequest.builder().route(selection).cache(CacheIntent.DISABLED).input(generation()).build()
    }

    private static ResponseHead head(int status) {
        def headers = ReceivedHeaders.builder(ReceptionLimits.builder().build())
            .accept('Content-Type', 'application/json').build()
        ResponseHead.builder(PROFILE).status(status).observedAt(Instant.EPOCH).headers(headers).build()
    }

    private static Bytes bytes(String text) {
        Bytes.copyOf(text.getBytes(UTF_8))
    }
}
