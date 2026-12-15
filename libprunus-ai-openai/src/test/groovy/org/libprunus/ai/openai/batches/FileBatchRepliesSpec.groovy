package org.libprunus.ai.openai.batches

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.BATCH_ROUTE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.DESTINATION

import java.time.Duration
import java.time.Instant
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.identity.BatchStageId
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.RemoteBatchId
import org.libprunus.ai.identity.RemoteFileId
import org.libprunus.ai.outcome.ObservationProblem
import org.libprunus.ai.outcome.ReceivedHeaders
import org.libprunus.ai.outcome.RefusalReason
import org.libprunus.ai.outcome.RetryAfter
import org.libprunus.ai.outcome.TransportEvidence
import org.libprunus.ai.protocol.BatchProtocol
import org.libprunus.ai.protocol.BatchProtocol.AcceptedObject
import org.libprunus.ai.protocol.BatchProtocol.ExactObject
import org.libprunus.ai.protocol.BatchProtocol.Locator
import org.libprunus.ai.protocol.BatchProtocol.OriginalWrite
import org.libprunus.ai.protocol.BatchProtocol.StatusResponse
import org.libprunus.ai.protocol.BatchProtocol.WriteResponse
import org.libprunus.ai.protocol.TransportExchange.ResponseHead
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class FileBatchRepliesSpec extends Specification {

    private static final RemoteBatchId BATCH = new RemoteBatchId('batch-leaf')
    private static final RemoteFileId FILE = new RemoteFileId('file-leaf')
    private static final String STATUS = '{"id":"batch-leaf","object":"batch","input_file_id":"file-leaf",' +
        '"endpoint":"/v1/responses","completion_window":"24h","status":"in_progress"}'
    private static final String DELETION = '{"id":"file-leaf","object":"file","deleted":true}'
    private static final String UPLOAD = '{"id":"file-leaf","object":"file","bytes":120,"purpose":"batch",' +
        '"filename":"input.jsonl","created_at":1}'
    private static final ReceptionLimits LIMITS = ReceptionLimits.builder().build()
    private static final BatchProtocol.SubmissionIdentity IDENTITY = new BatchProtocol.SubmissionIdentity(
        new BatchStageId('stage'), new ExchangeId('exchange'), new BatchProtocol.Origin(DESTINATION, BATCH_ROUTE),
        Bytes.copyOf(new byte[32]))
    private static final Bytes DIGEST = Bytes.copyOf(new byte[32])
    private final FileBatchReplies replies = new FileBatchReplies(LIMITS)

    def 'reports the observed pending state with the batch and input the provider names'() {
        given:
        def body = bytes(STATUS.dropRight(1).replace('in_progress', state) + ',"extension":{"nested":[false]}}')

        when:
        def result = replies.status(head(), body)

        then:
        result == new StatusResponse.Pending(BATCH, FILE)

        where:
        state << ['validating', 'in_progress', 'finalizing', 'cancelling']
    }

    def 'withholds status authority for a wrong object, endpoint, window, state, file reference, a truncated or malformed body, or an invalid exchange'() {
        when:
        def result = replies.status(head(status, media), bytes(body))

        then:
        result instanceof StatusResponse.Unavailable

        where:
        body                                            | status | media
        STATUS.replace('"batch"', '"file"')               | 200    | ['application/json']
        STATUS.replace('"batch"', 'null')                 | 200    | ['application/json']
        STATUS.replace('/v1/responses', '/v1/files')     | 200    | ['application/json']
        STATUS.replace('24h', '8h')                     | 200    | ['application/json']
        STATUS.replace('in_progress', 'unknown')        | 200    | ['application/json']
        STATUS.replace('"in_progress"', '7')            | 200    | ['application/json']
        STATUS.replace('in_progress', 'completed')      | 200    | ['application/json']
        STATUS.replace('"id":"batch-leaf",', '')        | 200    | ['application/json']
        STATUS.dropRight(1) + ',"output_file_id":7}'    | 200    | ['application/json']
        STATUS.dropRight(1) + ',"error_file_id":7}'     | 200    | ['application/json']
        STATUS.dropRight(1) + ',"extra":{"open":'      | 200    | ['application/json']
        STATUS.dropRight(1) + ',"extra":[1,'           | 200    | ['application/json']
        STATUS.dropRight(1) + ',"extra"'               | 200    | ['application/json']
        ''                                              | 200    | ['application/json']
        STATUS + '{}'                                   | 200    | ['application/json']
        '[' + STATUS + ']'                              | 200    | ['application/json']
        STATUS                                          | 404    | ['application/json']
        STATUS                                          | 200    | []
        STATUS                                          | 200    | ['text/plain']
        STATUS                                          | 200    | ['application/json', 'application/json']
    }

    def 'a finished batch releases only the result and error files the provider names, each by immutable ID'() {
        given:
        def files = (output == null ? '' : ',"output_file_id":"' + output + '"') +
            (error == null ? ',"error_file_id":null' : ',"error_file_id":"' + error + '"')
        def body = bytes(STATUS.replace('in_progress', 'completed').dropRight(1) + files + '}')

        when:
        def result = replies.status(head(), body)

        then:
        result == new StatusResponse.Ready(BATCH, FILE,
            Optional.ofNullable(output).map { new ExactObject(new RemoteFileId(it), new Locator.Immutable()) },
            Optional.ofNullable(error).map { new ExactObject(new RemoteFileId(it), new Locator.Immutable()) })

        where:
        output   | error
        'result' | 'errors'
        'result' | null
        null     | 'errors'
    }

    def 'a batch that ends without any file is failed with the provider state, except a completed one which is not trusted'() {
        given:
        def body = bytes(STATUS.replace('in_progress', state))

        when:
        def result = replies.status(head(), body)

        then:
        result == expected

        where:
        state       || expected
        'failed'    || failed('failed')
        'expired'   || failed('expired')
        'cancelled' || failed('cancelled')
        'completed' || new StatusResponse.Unavailable()
    }

    def 'reads the deletion acknowledgment only from a complete Files reply for a deleted file'() {
        when:
        def acknowledged = replies.deletedFile(head(status), bytes(body))

        then:
        acknowledged == expected

        where:
        body                                       | status || expected
        DELETION                                   | 200    || Optional.of(FILE)
        '{"note":{"nested":[false]},' + DELETION.substring(1) | 200 || Optional.of(FILE)
        DELETION.replace(',"deleted":true', '')   | 200    || Optional.empty()
        DELETION.replace('"file"', '"batch"')      | 200    || Optional.empty()
        DELETION.replace('true', 'false')          | 200    || Optional.empty()
        DELETION.replace('true', '"true"')         | 200    || Optional.empty()
        DELETION + '[]'                            | 200    || Optional.empty()
        DELETION.replace('"id":"file-leaf",', '')  | 200    || Optional.empty()
        DELETION.replace('file-leaf', '')          | 200    || Optional.empty()
        '{"id":'                                  | 200    || Optional.empty()
        DELETION                                   | 404    || Optional.empty()
    }

    def 'accepts an upload reply for the original frozen file and carries the exact object as evidence'() {
        given:
        def original = new OriginalWrite.Upload(IDENTITY, DIGEST)

        when:
        def response = replies.classifyWrite(original, head(), bytes(UPLOAD))

        then:
        def match = (response as WriteResponse.Accepted).match()
        def file = match.object() as AcceptedObject.File
        verifyAll {
            match.original() == IDENTITY
            file.id() == FILE
            file.fileDigest() == DIGEST
            file.cleanupTarget() == new ExactObject(FILE, new Locator.Immutable())
            file.evidence() == bytes(UPLOAD)
        }
    }

    def 'treats a successful upload reply that is not the batch input file or lacks its id as uncertain with an invalid-response problem'() {
        given:
        def original = new OriginalWrite.Upload(IDENTITY, DIGEST)

        when:
        def response = replies.classifyWrite(original, head(), bytes(body))

        then:
        def uncertain = response as WriteResponse.Uncertain
        verifyAll {
            uncertain.evidence().status().orElseThrow() == 200
            uncertain.evidence().problems() == [ObservationProblem.RESPONSE_INVALID] as Set
        }

        where:
        body << [
            UPLOAD.replace('"batch"', '"vision"'),
            UPLOAD.replace('input.jsonl', 'x.txt'),
            UPLOAD.replace('"file"', '"batch"'),
            UPLOAD.replace('"id":"file-leaf",', '')
        ]
    }

    def 'treats an upload reply with a status that is not 200 and not a definite rejection as uncertain with no problems'() {
        given:
        def original = new OriginalWrite.Upload(IDENTITY, DIGEST)

        when:
        def response = replies.classifyWrite(original, head(status), bytes(UPLOAD))

        then:
        def uncertain = response as WriteResponse.Uncertain
        verifyAll {
            uncertain.evidence().status().orElseThrow() == status
            uncertain.evidence().problems().isEmpty()
        }

        where:
        status << [429, 503, 300, 199]
    }

    def 'accepts a creation reply for the original input file, endpoint and window'() {
        when:
        def response = replies.classifyWrite(new OriginalWrite.Creation(IDENTITY, FILE), head(), bytes(body))

        then:
        response == new WriteResponse.Accepted(new BatchProtocol.SubmissionMatch(IDENTITY,
            new AcceptedObject.Container(BATCH, FILE)))

        where:
        body << [STATUS.replace('in_progress', 'validating')]
    }

    def 'treats a creation reply for another input file, endpoint, window or object, or without an id, as uncertain'() {
        when:
        def response = replies.classifyWrite(new OriginalWrite.Creation(IDENTITY, FILE), head(), bytes(body))

        then:
        response instanceof WriteResponse.Uncertain
        !(response instanceof WriteResponse.Accepted)

        where:
        body << [
            STATUS.replace('file-leaf', 'file-stem'),
            STATUS.replace('/v1/responses', '/v1/files'),
            STATUS.replace('24h', '8h'),
            STATUS.replace('"batch"', '"file"'),
            STATUS.replace('"id":"batch-leaf",', '')
        ]
    }

    def 'classifies a definite rejection as refused with its reason and keeps its status as transport evidence'() {
        given:
        def original = new OriginalWrite.Upload(IDENTITY, DIGEST)

        when:
        def response = replies.classifyWrite(original, head(status), bytes('{}'))

        then:
        def refused = response as WriteResponse.Refused
        verifyAll {
            refused.outcome().reason() == reason
            refused.outcome().evidence().transport().status().orElseThrow() == status
            !(response instanceof WriteResponse.Accepted)
        }

        where:
        status || reason
        400    || RefusalReason.INVALID_REQUEST
        401    || RefusalReason.AUTHENTICATION
        402    || RefusalReason.BILLING
        403    || RefusalReason.PERMISSION
        404    || RefusalReason.MODEL_OR_RESOURCE_UNAVAILABLE
        409    || RefusalReason.CONFLICT
        413    || RefusalReason.TOO_LARGE
        422    || RefusalReason.INVALID_REQUEST
    }

    def 'classifies a rate limit as turned away carrying the delay the transport read'() {
        given:
        def original = new OriginalWrite.Upload(IDENTITY, DIGEST)
        def received = ResponseHead.builder(PROFILE).status(429).observedAt(Instant.EPOCH)
            .headers(ReceivedHeaders.builder(LIMITS).accept('Content-Type', 'application/json').build())
            .retryAfter(delay).build()

        when:
        def result = replies.classifyWrite(original, received, bytes('{}'))

        then:
        verifyAll {
            result instanceof WriteResponse.TurnedAway
            (result as WriteResponse.TurnedAway).outcome().delay() == delay
        }

        where:
        delay << [
            new RetryAfter.Valid(Duration.ofSeconds(7)),
            new RetryAfter.Missing(),
            new RetryAfter.Invalid(),
            ReceivedHeaders.builder(LIMITS).accept('Retry-After', '99999999999999999999').build()
                .inspectRetryAfter(Instant.EPOCH)
        ]
    }

    def 'classifies a rate limit whose Retry-After the transport did not inspect as uncertain'() {
        when:
        def result = replies.classifyWrite(new OriginalWrite.Upload(IDENTITY, DIGEST), head(429), bytes('{}'))

        then:
        result instanceof WriteResponse.Uncertain
        !(result instanceof WriteResponse.TurnedAway)
    }

    private static StatusResponse failed(String state) {
        new StatusResponse.Failed(BATCH, FILE, TransportEvidence.builder().status(200).providerCode(state).build())
    }

    private static ResponseHead head(int status = 200, List<String> media = ['application/json']) {
        def headers = ReceivedHeaders.builder(LIMITS)
        media.each { headers.accept('Content-Type', it) }
        ResponseHead.builder(PROFILE).status(status).observedAt(Instant.EPOCH).headers(headers.build()).build()
    }

    private static Bytes bytes(String text) {
        Bytes.copyOf(text.getBytes(UTF_8))
    }
}
