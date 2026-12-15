package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.nio.ByteBuffer
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.schema.Strictness
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.*
import spock.lang.Specification

class BatchSnapshotPayloadIntegrationSpec extends Specification {
    private static final int ENVELOPE_HEADER_BYTES = 11
    private static final int PAYLOAD_LENGTH_OFFSET = 7
    private static final String SCHEMA_MARKER = 'kite-schema'
    private static final String EXACT_OBJECT_HEX = '0000000c65786163742d6f626a656374'
    private static final JsonValue SCHEMA = new JsonObject([new JsonMember('kite',
        new JsonArray([new JsonString('paper'), new JsonNumber('3'), JsonBoolean.TRUE, JsonBoolean.FALSE,
            JsonNull.NULL, new JsonArray([]), new JsonObject([])]))])

    def "a lookup snapshot restores the pinned member decoder and cutoff for #answerShape"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def cutoff = NOW.plusSeconds(5)
        def input = fixture.member(FIRST, [generation: [format: format, maximumOutputTokens: 27], notAfter: cutoff])
        def stage = frozenUpload(client, fixture.preparation([input]))
        def observed = []

        when:
        def snapshot = client.saveLookup(stage)
        def restored = client.restore(snapshot, { bytes, purpose ->
            observed.add([bytes, purpose])
            true
        })

        then:
        restored instanceof BatchRestoration.Lookup
        def lookup = restored.stage().lookupFacts().orElseThrow()
        def member = lookup.manifest().memberFacts(input.id()).orElseThrow()
        def originalDecoding = stage.fields().manifest().decoding(member.member()).orElseThrow()
        def restoredDecoding = lookup.manifest().decoding(member.member()).orElseThrow()
        verifyAll {
            restored.stage() == stage.fields().original()
            lookup.requestDigest() == digest(stage.fields().request().body())
            lookup.manifest().earliestMemberStart() == Optional.of(cutoff)
            originalDecoding.decoding().format() == format
            restoredDecoding.route() == stage.fields().original().route()
            restoredDecoding == originalDecoding
            lookup.manifest().decoding(new BatchMember(input.id(), 1)).empty
            lookup.manifest().decoding(new BatchMember(new org.libprunus.ai.identity.CustomId(SECOND), 0)).empty
            member.decoding().format() == format
            member.decoding().maximumOutputTokens() == 27
            member.notAfter() == Optional.of(cutoff)
            observed.size() == 1
            observed.first()[0] == snapshot
            observed.first()[1] == BatchRecoveryPurpose.LOOKUP
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        answerShape           | format
        'JSON object'         | new AnswerFormat.JsonObject()
        'JSON text'           | new AnswerFormat.JsonText(SCHEMA)
        'relaxed JSON schema' | new AnswerFormat.JsonSchema(SCHEMA, Strictness.RELAXED)
        'strict JSON schema'  | new AnswerFormat.JsonSchema(SCHEMA, Strictness.STRICT)
    }

    def "saving a lookup writes the fixed manifest bytes of #answerShape"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def input = fixture.member(FIRST, [generation: [format: format, maximumOutputTokens: 27], notAfter: NOW.plusSeconds(5)])
        def stage = frozenUpload(client, fixture.preparation([input], '17'))

        when:
        def snapshot = HexFormat.of().formatHex(client.saveLookup(stage).toArray())

        then:
        verifyAll {
            snapshot.contains(expected)
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        answerShape           | format                                                          || expected
        'text'                | new AnswerFormat.Text()                                         || '0000000862617463682d313700000001000000056e6f727468010000001b01000000006955b90500000000'
        'JSON object'         | new AnswerFormat.JsonObject()                                   || '0000000862617463682d313700000001000000056e6f727468020000001b01000000006955b90500000000'
        'JSON text'           | new AnswerFormat.JsonText(new JsonString(SCHEMA_MARKER))        || '0000000862617463682d313700000001000000056e6f727468030000000d226b6974652d736368656d61220000001b01000000006955b90500000000'
        'relaxed JSON schema' | new AnswerFormat.JsonSchema(new JsonString(SCHEMA_MARKER), Strictness.RELAXED) || '0000000862617463682d313700000001000000056e6f727468040000000d226b6974652d736368656d6122010000001b01000000006955b90500000000'
        'strict JSON schema'  | new AnswerFormat.JsonSchema(new JsonString(SCHEMA_MARKER), Strictness.STRICT)  || '0000000862617463682d313700000001000000056e6f727468040000000d226b6974652d736368656d6122020000001b01000000006955b90500000000'
    }

    def "a cleanup snapshot starts with stage tag #stageHex and ends with the fixed bytes of #kind and its locator"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def original = kind == BatchObjectKind.INPUT ? fixture.file().upload() : fixture.accepted().creation()
        def object = fixture.object(original, kind, 'exact-object', locator)

        when:
        def snapshot = client.saveCleanup(object)

        then:
        verifyAll {
            HexFormat.of().formatHex(snapshot.toArray(), ENVELOPE_HEADER_BYTES, ENVELOPE_HEADER_BYTES + 1) == stageHex
            HexFormat.of().formatHex(snapshot.toArray()).endsWith(kindHex + EXACT_OBJECT_HEX + locatorHex)
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        kind                       | kindHex | stageHex | locator | locatorHex
        BatchObjectKind.INPUT     | '01'    | '01'     | new ObjectLocator.Versioned(new ObjectVersion(VERSION)) | '010000000d67656e65726174696f6e2d3137'
        BatchObjectKind.INPUT     | '01'    | '01'     | new ObjectLocator.Immutable() | '02'
        BatchObjectKind.RESULT    | '02'    | '02'     | new ObjectLocator.Versioned(new ObjectVersion(VERSION)) | '010000000d67656e65726174696f6e2d3137'
        BatchObjectKind.RESULT    | '02'    | '02'     | new ObjectLocator.Immutable() | '02'
        BatchObjectKind.ERROR     | '03'    | '02'     | new ObjectLocator.Versioned(new ObjectVersion(VERSION)) | '010000000d67656e65726174696f6e2d3137'
        BatchObjectKind.ERROR     | '03'    | '02'     | new ObjectLocator.Immutable() | '02'
        BatchObjectKind.CONTAINER | '04'    | '02'     | new ObjectLocator.Versioned(new ObjectVersion(VERSION)) | '010000000d67656e65726174696f6e2d3137'
        BatchObjectKind.CONTAINER | '04'    | '02'     | new ObjectLocator.Immutable() | '02'
    }

    def "restore refuses a cleanup snapshot whose #field tag is #value before consulting authority"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def object = fixture.object(fixture.accepted().creation(), BatchObjectKind.RESULT, 'exact-object', new ObjectLocator.Immutable())
        def valid = client.saveCleanup(object).toArray()
        valid[valid.length - fromEnd] = (byte) value
        def supplied = Bytes.copyOf(valid)
        def authorized = []
        def log = new RefusalLogCapture()

        when:
        def restored = client.restore(supplied, { bytes, purpose ->
            authorized.add(purpose)
            true
        })

        then:
        verifyAll {
            restored == new BatchRestoration.Refused()
            authorized.empty
            fixture.peer.requests().empty
        }
        log.assertRefusal(RefusalRule.CONTAINER_FORMAT.label(), 'batch snapshot envelope')

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        field     | fromEnd                                     | value
        'object'  | 1 + Integer.BYTES + 'exact-object'.length() + 1 | 0
        'object'  | 1 + Integer.BYTES + 'exact-object'.length() + 1 | 5
        'locator' | 1                                           | 0
        'locator' | 1                                           | 3
    }

    def "restore refuses a lookup cut off at #field plus #inside bytes before consulting authority"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def format = new AnswerFormat.JsonSchema(new JsonString(SCHEMA_MARKER), Strictness.STRICT)
        def input = fixture.member(FIRST, [generation: [format: format], notAfter: NOW.plusSeconds(5)])
        def stage = frozenUpload(client, fixture.preparation([input]))
        def supplied = truncateLookup(client.saveLookup(stage), field, inside)
        def authorized = []
        def log = new RefusalLogCapture()

        when:
        def restored = client.restore(supplied, { bytes, purpose ->
            authorized.add(purpose)
            true
        })

        then:
        verifyAll {
            restored == new BatchRestoration.Refused()
            authorized.empty
            fixture.peer.requests().empty
        }
        log.assertRefusal(RefusalRule.CONTAINER_FORMAT.label(), 'batch snapshot envelope')

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        field                    | inside
        LookupField.ANSWER_FORMAT | 0
        LookupField.SCHEMA        | 2
        LookupField.SCHEMA        | 6
        LookupField.STRICTNESS    | 0
        LookupField.MEMBER_NANOS  | 0
        LookupField.MEMBER_NANOS  | 2
    }

    def "restore refuses #defect before consulting authority"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def format = new AnswerFormat.JsonSchema(new JsonString(SCHEMA_MARKER), Strictness.STRICT)
        def input = fixture.member(FIRST, [generation: [format: format], notAfter: NOW.plusSeconds(5)])
        def stage = frozenUpload(client, fixture.preparation([input]))
        def valid = client.saveLookup(stage)
        def supplied = changeLookup(valid, defect, replacement)
        def authorized = []
        def log = new RefusalLogCapture()

        when:
        def restored = client.restore(supplied, { bytes, purpose ->
            authorized.add(purpose)
            true
        })

        then:
        verifyAll {
            restored == new BatchRestoration.Refused()
            authorized.empty
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }
        log.assertRefusal(RefusalRule.CONTAINER_FORMAT.label(), 'batch snapshot envelope')

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        defect                         | replacement
        LookupField.MAGIC              | utf8('QB').toArray()
        LookupField.PURPOSE            | tag(9)
        LookupField.STAGE_KIND         | tag(9)
        LookupField.STAGE_ID_LENGTH    | integer(-1)
        LookupField.STAGE_ID_LENGTH    | integer(Integer.MAX_VALUE)
        LookupField.STAGE_ID_LENGTH    | integer(ConstructionBounds.PROFILE.identifierLength() * 4)
        LookupField.STAGE_ID_FIRST     | tag(0xc0)
        LookupField.STAGE_ID           | framed(utf8('\uFEFFupload-17'))
        LookupField.MEMBER_COUNT       | integer(0)
        LookupField.MEMBER_COUNT       | integer(ConstructionBounds.PROFILE.items() + 1)
        LookupField.MEMBER_COUNT       | integer(200)
        LookupField.MEMBER_COUNT       | integer(ConstructionBounds.PROFILE.items())
        LookupField.MEMBER_COUNT       | integer(Integer.MAX_VALUE)
        LookupField.STAGE_KIND         | tag(0)
        LookupField.ANSWER_FORMAT      | tag(0)
        LookupField.ANSWER_FORMAT      | tag(5)
        LookupField.ANSWER_FORMAT      | tag(0xff)
        LookupField.ANSWER_FORMAT      | tag(9)
        LookupField.SCHEMA             | framed(utf8(''))
        LookupField.SCHEMA             | framed(utf8(' '))
        LookupField.SCHEMA             | framed(utf8('[ 1 ]'))
        LookupField.SCHEMA             | framed(utf8('[1'))
        LookupField.SCHEMA             | framed(utf8('{"kite":'))
        LookupField.SCHEMA             | framed(utf8('{"kite":1'))
        LookupField.STRICTNESS         | tag(0)
        LookupField.STRICTNESS         | tag(3)
        LookupField.STRICTNESS         | tag(9)
        LookupField.MEMBER_NANOS       | integer(-1)
        LookupField.MEMBER_NANOS       | integer(1_000_000_000)
        LookupField.TRAILING           | tag(0)
    }

    def "restore consults the authority before refusing a different #binding"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def member = fixture.member(FIRST, [generation: [format: new AnswerFormat.JsonText(new JsonString(SCHEMA_MARKER))]])
        def stage = frozenUpload(client, fixture.preparation([member]))
        def supplied = changeLookup(client.saveLookup(stage), binding, replacement)
        def authorized = []
        def log = new RefusalLogCapture()

        when:
        def restored = client.restore(supplied, { bytes, purpose ->
            authorized.add([bytes, purpose])
            true
        })

        then:
        verifyAll {
            restored == new BatchRestoration.Refused()
            authorized.size() == 1
            authorized.first()[0] == supplied
            authorized.first()[1] == BatchRecoveryPurpose.LOOKUP
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }
        log.assertRefusal(RefusalRule.BINDING.label(), 'batch snapshot envelope')

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        binding                     | replacement
        LookupField.PROTOCOL        | framed(utf8('other-protocol'))
        LookupField.ADAPTER_VERSION | framed(utf8('other-version'))
    }

    def "acceptance restore refuses #timingDefect after exact snapshot authorization"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def batch = fixture.accepted()
        def original = batch.timing()
        def supplied = switch (timingDefect) {
            case TimingDefect.ABSENT -> new BatchAcceptanceReading.Unavailable()
            case TimingDefect.ACCEPTED_AT -> recorded(original.acceptedAt().plusSeconds(1), original.resultDeadline())
            case TimingDefect.RESULT_DEADLINE -> recorded(original.acceptedAt(), original.resultDeadline().plusSeconds(1))
            case TimingDefect.SHORT_WINDOW -> recorded(original.acceptedAt(), original.resultDeadline().minusSeconds(1))
        }
        def saved = timingDefect == TimingDefect.SHORT_WINDOW ? acceptanceVariant(batch, [timing: supplied.timing()]) : batch
        def snapshot = client.saveAccepted(saved)
        def observed = []
        def inspected = []
        fixture.authority.readAcceptance = { acceptance ->
            inspected.add(acceptance)
            supplied
        }
        def log = new RefusalLogCapture()

        when:
        def result = client.restore(snapshot, { bytes, purpose ->
            observed.add([bytes, purpose])
            true
        })

        then:
        verifyAll {
            result == new BatchRestoration.Refused()
            observed.size() == 1
            observed.first()[0] == snapshot
            observed.first()[1] == BatchRecoveryPurpose.ACCEPTED_BATCH
            inspected.size() == 1
            inspected.first().creation() == batch.creation()
            inspected.first().remote() == batch.id()
            inspected.first().resultWindow() == RESULT_WINDOW
            fixture.authority.acceptanceCalls.get() == 1
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }
        log.assertRefusal(RefusalRule.BINDING.label(), 'batch snapshot envelope')

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        timingDefect << TimingDefect.values()
    }

    def "saving a lookup refuses a snapshot budget that cuts off #field"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def format = new AnswerFormat.JsonText(new JsonString(SCHEMA_MARKER))
        def stage = frozenUpload(client, fixture.preparation([fixture.member(FIRST, [generation: [format: format]])]))
        def valid = client.saveLookup(stage)
        int schemaOffset = new String(valid.toArray(), java.nio.charset.StandardCharsets.ISO_8859_1)
            .indexOf('"' + SCHEMA_MARKER + '"') - Integer.BYTES
        assert schemaOffset > ENVELOPE_HEADER_BYTES
        def cap = switch (field) {
            case SaveField.HEADER -> ENVELOPE_HEADER_BYTES
            case SaveField.STAGE_ID_LENGTH -> ENVELOPE_HEADER_BYTES + 2
            case SaveField.STAGE_ID_VALUE -> ENVELOPE_HEADER_BYTES + 9
            case SaveField.SCHEMA_LENGTH -> schemaOffset
            case SaveField.SCHEMA_VALUE -> schemaOffset + Integer.BYTES + 2
            case SaveField.FINAL_DIGEST -> valid.size() - 1
        }
        def limited = fixture.open(true, ConstructionBounds.builder().batchSnapshotBytes(cap).build()).batch()
        def log = new RefusalLogCapture()

        when:
        limited.saveLookup(stage)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Batch snapshot envelope exceeds the byte limit'
        fixture.authority.committedWrites().empty
        fixture.peer.requests().empty
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'batch snapshot envelope')

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        field << SaveField.values()
    }

    private static BatchAcceptanceReading.Recorded recorded(java.time.Instant acceptedAt, java.time.Instant resultDeadline) {
        new BatchAcceptanceReading.Recorded(AcceptanceTiming.builder().acceptedAt(acceptedAt).resultDeadline(resultDeadline).build())
    }

    private enum TimingDefect {
        ABSENT, ACCEPTED_AT, RESULT_DEADLINE, SHORT_WINDOW
    }

    private enum SaveField {
        HEADER, STAGE_ID_LENGTH, STAGE_ID_VALUE, SCHEMA_LENGTH, SCHEMA_VALUE, FINAL_DIGEST
    }

    private static FrozenBatchStage.Upload frozenUpload(BatchClient client, BatchPreparation request) {
        def prepared = client.prepare(request)
        assert prepared instanceof BatchPreparing.Prepared
        (FrozenBatchStage.Upload) prepared.stage()
    }

    private static byte[] tag(int value) {
        [value] as byte[]
    }

    private static byte[] integer(int value) {
        ByteBuffer.allocate(Integer.BYTES).putInt(value).array()
    }

    private static byte[] framed(Bytes value) {
        ByteBuffer.allocate(Integer.BYTES + value.size()).putInt(value.size()).put(value.toArray()).array()
    }

    private static Bytes changeLookup(Bytes snapshot, LookupField field, byte[] replacement) {
        def source = snapshot.toArray()
        def (start, width) = lookupSpan(source, field)
        def edited = ByteBuffer.allocate(source.length - width + replacement.length)
            .put(source, 0, start).put(replacement).put(source, start + width, source.length - start - width)
        edited.putInt(PAYLOAD_LENGTH_OFFSET, edited.capacity() - ENVELOPE_HEADER_BYTES)
        Bytes.copyOf(edited.array())
    }

    private static Bytes truncateLookup(Bytes snapshot, LookupField field, int inside) {
        def source = snapshot.toArray()
        def (start) = lookupSpan(source, field)
        def edited = ByteBuffer.allocate(start + inside).put(source, 0, start + inside)
        edited.putInt(PAYLOAD_LENGTH_OFFSET, edited.capacity() - ENVELOPE_HEADER_BYTES)
        Bytes.copyOf(edited.array())
    }

    private static List<Integer> lookupSpan(byte[] source, LookupField field) {
        def buffer = ByteBuffer.wrap(source)
        buffer.position(ENVELOPE_HEADER_BYTES + 1)
        def stageId = textSpan(buffer)
        7.times { textSpan(buffer) }
        def protocol = textSpan(buffer)
        textSpan(buffer)
        def adapterVersion = textSpan(buffer)
        buffer.position(buffer.position() + ConstructionBounds.SHA256_BYTES)
        textSpan(buffer)
        int memberCount = buffer.position()
        buffer.getInt()
        textSpan(buffer)
        int answerFormat = buffer.position()
        int formatTag = buffer.get()
        def schema = textSpan(buffer)
        int strictness = buffer.position()
        if (formatTag == 4) {
            buffer.get()
        }
        buffer.getInt()
        int memberNanos = buffer.position() + 1 + Long.BYTES

        return switch (field) {
            case LookupField.MAGIC -> [0, 2]
            case LookupField.PURPOSE -> [PAYLOAD_LENGTH_OFFSET - 1, 1]
            case LookupField.STAGE_KIND -> [ENVELOPE_HEADER_BYTES, 1]
            case LookupField.STAGE_ID_LENGTH -> [stageId[0], Integer.BYTES]
            case LookupField.STAGE_ID_FIRST -> [stageId[0] + Integer.BYTES, 1]
            case LookupField.STAGE_ID -> stageId
            case LookupField.PROTOCOL -> protocol
            case LookupField.ADAPTER_VERSION -> adapterVersion
            case LookupField.MEMBER_COUNT -> [memberCount, Integer.BYTES]
            case LookupField.ANSWER_FORMAT -> [answerFormat, 1]
            case LookupField.SCHEMA -> schema
            case LookupField.STRICTNESS -> [strictness, 1]
            case LookupField.MEMBER_NANOS -> [memberNanos, Integer.BYTES]
            case LookupField.TRAILING -> [source.length, 0]
        }
    }

    private static List<Integer> textSpan(ByteBuffer input) {
        int start = input.position()
        int width = Integer.BYTES + input.getInt()
        input.position(start + width)
        [start, width]
    }

    private enum LookupField {
        MAGIC, PURPOSE, STAGE_KIND, STAGE_ID_LENGTH, STAGE_ID_FIRST, STAGE_ID, PROTOCOL, ADAPTER_VERSION,
        MEMBER_COUNT, ANSWER_FORMAT, SCHEMA, STRICTNESS, MEMBER_NANOS, TRAILING
    }
}
