package org.libprunus.ai.openai.batches

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.MEMBER_RESPONSE

import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.identity.CustomId
import org.libprunus.ai.protocol.BatchProtocol.MemberDecoding
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.wire.JsonRecordReader
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonToken
import spock.lang.Specification

class BatchMemberResponseSpec extends Specification {

    private static final CustomId LEAF = new CustomId('leaf')
    private static final MemberDecoding DECODING = new MemberDecoding(new AnswerFormat.Text(), 16)
    private static final String ROW = new String(MEMBER_RESPONSE.toArray(), UTF_8)

    def 'unpacks the inner response for the original member at the exact record limit and ignores unknown fields'() {
        given:
        def body = ROW.replace('"response":{', '"metadata":{"tag":[1]},"response":{"metadata":{"tag":[0]},')
        def wire = Bytes.copyOf(body.getBytes(UTF_8))
        def reader = JsonRecordReader.open(ReceptionLimits.builder().recordBytes(wire.size()).build())

        when:
        def match = BatchMemberResponse.read(wire, reader, PROFILE) { id ->
            id == LEAF ? Optional.of(DECODING) : Optional.empty()
        }.orElseThrow()

        then:
        def cursor = match.body().cursor()
        assert cursor.next()
        JsonToken start = cursor.token()
        def textFields = [:]
        while (cursor.next() && cursor.token() == JsonToken.MEMBER_NAME) {
            String field = cursor.text()
            assert cursor.next()
            if (cursor.token() == JsonToken.STRING) {
                textFields[field] = cursor.text()
            } else {
                assert cursor.skipValue()
            }
        }
        verifyAll {
            match.id() == LEAF
            match.decoding() == DECODING
            start == JsonToken.START_OBJECT
            cursor.token() == JsonToken.END_OBJECT
            textFields['object'] == 'response'
            textFields['id'] == 'answer-leaf'
        }
    }

    def 'returns no body when only the original member identity differs'() {
        given:
        def reader = JsonRecordReader.open(ReceptionLimits.builder().build())
        def permitted = new CustomId('stem')

        when:
        def match = BatchMemberResponse.read(MEMBER_RESPONSE, reader, PROFILE) { id ->
            id == permitted ? Optional.of(DECODING) : Optional.empty()
        }

        then:
        match.empty
    }

    def 'refuses an invalid or oversized member envelope before consulting the original manifest'() {
        given:
        def bytes = Bytes.copyOf(row.getBytes(UTF_8))
        def reader = JsonRecordReader.open(ReceptionLimits.builder().recordBytes(bytes.size() - excess)
            .jsonDepth(depth).build())
        def consulted = []

        when:
        def match = BatchMemberResponse.read(bytes, reader, PROFILE) { id ->
            consulted.add(id)
            Optional.of(DECODING)
        }

        then:
        verifyAll {
            match.empty
            consulted.empty
        }

        where:
        row                                                                    | excess | depth
        ROW                                                                    | 1      | 16
        ROW.replace('"error":null}', '"error":{"code":"batch_expired"}}')      | 0      | 16
        ROW.replace('"status_code":200', '"status_code":"200"')                | 0      | 16
        ROW.replace('"status_code":200', '"status_code":500')                  | 0      | 16
        ROW.replace('"custom_id":"leaf"', '"custom_id":3')                        | 0      | 16
        ROW.replace('"body":{', '"body":[{').replace('}}},"error":null', '}}]},"error":null') | 0 | 16
        ROW.replace('"custom_id":"leaf",', '')                                  | 0      | 16
        ROW.replace('"custom_id":"leaf"', '"custom_id":"leaf","custom_id":"stem"') | 0   | 16
        ROW + '{}'                                                             | 0      | 16
        ROW.replace('"error":null}', '"other":[[[[[[[[0]]]]]]]],"error":null}') | 0     | 8
        '{"custom_id":"leaf","response":null,"error":{"code":"batch_expired"}}' | 0      | 16
        '{"object":"batch","status":"expired"}'                                 | 0      | 16
    }
}
