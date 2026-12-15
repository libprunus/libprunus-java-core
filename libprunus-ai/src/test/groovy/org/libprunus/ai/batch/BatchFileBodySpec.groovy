package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.FIRST
import static org.libprunus.ai.batch.fixture.BatchTestData.FIRST_LINE
import static org.libprunus.ai.batch.fixture.BatchTestData.SECOND
import static org.libprunus.ai.batch.fixture.BatchTestData.SECOND_LINE
import static org.libprunus.ai.batch.fixture.BatchTestData.modelWithUploadCap
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.request.InstructionVersion
import org.libprunus.ai.request.VersionedText
import org.libprunus.json.JsonLimits
import spock.lang.Specification

class BatchFileBodySpec extends Specification {
    def 'projection overflow refuses before the batch member encoder or transport'() {
        given:
        def fixture = new BatchTestData(bounds: ConstructionBounds.builder().batchFileBytes(5).build())
        def client = fixture.open().batch()
        def request = fixture.preparation([fixture.member(FIRST)])

        when:
        def result = client.prepare(request)

        then:
        result == new BatchPreparing.Refused(BatchPreparationProblem.LIMIT_EXCEEDED)
        fixture.protocol.memberBudgets.empty
        fixture.peer.requests().empty

        cleanup:
        fixture?.close()
    }

    def "the #shape file at #bytesOverCap bytes over cap preserves complete JSONL or refuses before framing"() {
        given:
        def expected = utf8(jsonl)
        def fileCap = expected.size() - bytesOverCap
        def bounds = ConstructionBounds.builder().batchFileBytes(fileCap).build()
        def fixture = new BatchTestData(bounds: bounds)
        def client = fixture.open().batch()
        def members = ids.collect { fixture.member(it) }
        def request = fixture.preparation(members)

        when:
        def outcome = client.prepare(request)

        then:
        verifyAll {
            if (bytesOverCap == 0) {
                assert outcome instanceof BatchPreparing.Prepared
                assert outcome.stage() instanceof FrozenBatchStage.Upload
                def boundary = fixture.protocol.boundaries.first()
                def expectedBody = utf8('--' + boundary +
                    '\r\nContent-Disposition: form-data; name="file"; filename="batch.jsonl"\r\n' +
                    'Content-Type: application/jsonl\r\n\r\n' + jsonl + '\r\n--' + boundary + '--\r\n')
                assert outcome.stage().fields().request().body() == expectedBody
            } else {
                assert outcome == new BatchPreparing.Refused(BatchPreparationProblem.LIMIT_EXCEEDED)
                assert fixture.protocol.boundaries.empty
            }
            fixture.protocol.memberBudgets.size() == ids.size()
            fixture.protocol.memberBudgets.first() == fileCap - 1
            request.members() == members
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        shape               | ids             | jsonl                                 | bytesOverCap
        'multibyte line'     | [FIRST]         | FIRST_LINE + '\n'                     | 0
        'multibyte line'     | [FIRST]         | FIRST_LINE + '\n'                     | 1
        'two complete lines' | [FIRST, SECOND] | FIRST_LINE + '\n' + SECOND_LINE + '\n' | 0
        'two complete lines' | [FIRST, SECOND] | FIRST_LINE + '\n' + SECOND_LINE + '\n' | 1
    }

    def "the fixed JSON line ceiling accepts the exact size including LF and refuses one byte over"() {
        given:
        def lineCap = JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS
        def bounds = ConstructionBounds.builder().manifestUtf8Bytes(lineCap).batchFileBytes(lineCap + 1).build()
        def fixture = new BatchTestData(bounds: bounds, model: modelWithUploadCap(2L * lineCap))
        def client = fixture.open().batch()
        def emptyLine = '{"custom_id":"' + FIRST + '","input":""}'
        def instructionText = 'a'.repeat(lineCap - utf8(emptyLine + '\n').size() + bytesOverCap)
        def instruction = new VersionedText(new InstructionVersion('fixture/instruction/line-limit/1'),
            instructionText)
        def jsonl = utf8('{"custom_id":"' + FIRST + '","input":"' + instructionText + '"}\n')
        assert jsonl.size() == lineCap + bytesOverCap
        def request = fixture.preparation([fixture.member(FIRST, [generation: [instruction: instruction]])])

        when:
        def outcome = client.prepare(request)

        then:
        verifyAll {
            fixture.protocol.memberBudgets == [lineCap - 1]
            if (bytesOverCap == 0) {
                assert outcome instanceof BatchPreparing.Prepared
                assert fixture.protocol.boundaries.size() == 1
                def facts = outcome.stage().fields().original().lookupFacts().orElseThrow()
                assert facts.fileDigest() == BatchFileBody.digest(jsonl)
            } else {
                assert outcome == new BatchPreparing.Refused(BatchPreparationProblem.LIMIT_EXCEEDED)
                assert fixture.protocol.boundaries.empty
            }
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        bytesOverCap << [0, 1]
    }

    def "a multipart collision inside the JSON string advances from the first candidate to the second"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def instruction = new VersionedText(new InstructionVersion('fixture/instruction/boundary/1'),
            'Marker 3 contains b-d2fc inside the JSON string.')
        def member = fixture.member(FIRST, [generation: [instruction: instruction]])
        def request = fixture.preparation([member])
        def secondCandidate = 'b-d2fc76639207593d9d1ef19b3e997df912d1a8da41419f6be1099dbb54801a7f-01'
        def expectedBody = utf8('--' + secondCandidate +
            '\r\nContent-Disposition: form-data; name="file"; filename="batch.jsonl"\r\n' +
            'Content-Type: application/jsonl\r\n\r\n' +
            '{"custom_id":"north","input":"Marker 3 contains b-d2fc inside the JSON string."}\n' +
            '\r\n--' + secondCandidate + '--\r\n')

        when:
        def outcome = client.prepare(request)

        then:
        outcome instanceof BatchPreparing.Prepared
        outcome.stage() instanceof FrozenBatchStage.Upload
        def upload = outcome.stage().fields().request()
        def contentType = upload.headers().find { it.name().equalsIgnoreCase('Content-Type') }
        def body = upload.body()
        verifyAll {
            contentType?.value() == 'multipart/form-data; boundary=' + secondCandidate
            body.size() > 0
            expectedBody.size() > 0
            body.size() == expectedBody.size()
            body == expectedBody
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "an internal closing delimiter for #collisionCount candidates advances the boundary or refuses when exhausted"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def request = fixture.preparation([fixture.member(FIRST)])
        def hash = 'ee86f497c4fd352e2b333de93390ca334bfd6664810d90b226566598a2ad1f02'
        def candidates = ['b-ee86'] + (1..15).collect { 'b-' + hash + '-' + HexFormat.of().toHexDigits((byte) it) }
        def payload = candidates.take(collisionCount).collect { '\r\n--' + it + '--\r\ninside' }.join()
        fixture.protocol.uploadPayloadSuffix = payload

        when:
        def outcome = client.prepare(request)

        then:
        verifyAll {
            if (exhausted) {
                assert outcome == new BatchPreparing.Refused(BatchPreparationProblem.LIMIT_EXCEEDED)
                assert fixture.protocol.boundaries.size() == candidates.size()
            } else {
                assert outcome instanceof BatchPreparing.Prepared
                assert outcome.stage() instanceof FrozenBatchStage.Upload
                def upload = outcome.stage().fields().request()
                def boundary = 'b-ee86f497c4fd352e2b333de93390ca334bfd6664810d90b226566598a2ad1f02-01'
                assert upload.headers().find { it.name().equalsIgnoreCase('Content-Type') }?.value() ==
                    'multipart/form-data; boundary=' + boundary
                assert upload.body() == utf8('--' + boundary +
                    '\r\nContent-Disposition: form-data; name="file"; filename="batch.jsonl"\r\n' +
                    'Content-Type: application/jsonl\r\n\r\n' + FIRST_LINE + '\n\r\n--' + boundary + '\r\n' + payload +
                    '\r\n--' + boundary + '--\r\n')
            }
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        collisionCount || exhausted
        1              || false
        16             || true
    }

    def "the route cap accepts the exact multipart size and refuses one byte over even when JSONL fits"() {
        given:
        def boundary = 'b-ee86'
        def jsonl = FIRST_LINE + '\n'
        def trailingPayload = 'Content-Disposition: form-data; name="purpose"\r\n\r\nbatch π'
        def expectedBody = utf8('--' + boundary + '\r\n' +
            'Content-Disposition: form-data; name="file"; filename="batch.jsonl"\r\n' +
            'Content-Type: application/jsonl\r\n\r\n' + jsonl + '\r\n--' + boundary + '\r\n' + trailingPayload +
            '\r\n--' + boundary + '--\r\n')
        def uploadCap = expectedBody.size() - bytesOverCap
        assert utf8(jsonl).size() < uploadCap
        def fixture = new BatchTestData(model: modelWithUploadCap(uploadCap))
        fixture.protocol.uploadPayloadSuffix = trailingPayload
        def client = fixture.open().batch()
        def request = fixture.preparation([fixture.member(FIRST)])
        def log = new RefusalLogCapture()

        when:
        def outcome = client.prepare(request)

        then:
        fixture.protocol.boundaries.size() == 1
        fixture.protocol.boundaries.first() == boundary
        verifyAll {
            if (bytesOverCap == 0) {
                assert outcome instanceof BatchPreparing.Prepared
                assert outcome.stage() instanceof FrozenBatchStage.Upload
                def body = outcome.stage().fields().request().body()
                assert body.size() == uploadCap
                assert body == expectedBody
            } else {
                assert outcome == new BatchPreparing.Refused(BatchPreparationProblem.LIMIT_EXCEEDED)
                log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'batch file body')
            }
            fixture.authority.consumeCalls.get() == 0
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        bytesOverCap << [0, 1]
    }
}
