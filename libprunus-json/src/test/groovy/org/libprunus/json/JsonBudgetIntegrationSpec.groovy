package org.libprunus.json

import static org.libprunus.json.fixture.JsonWritingFixture.codePoint
import static org.libprunus.json.fixture.JsonWritingFixture.sha256
import static org.libprunus.json.fixture.JsonWritingFixture.text
import static org.libprunus.json.fixture.JsonWritingFixture.utf8

import java.security.MessageDigest
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.fixture.RefusalLog
import spock.lang.Isolated
import spock.lang.Shared
import spock.lang.Specification

@Isolated
class JsonBudgetIntegrationSpec extends Specification {

    private enum Destination {
        BYTES,
        BYTES_AND_DIGEST
    }

    private enum ReaderSource {
        CONTIGUOUS,
        CHUNKED
    }

    private enum WriterMode {
        ORDINARY,
        CANONICAL
    }

    private enum RefusalBoundary {
        CODE_POINT_CONFIGURATION('limits code point configuration'),
        DEPTH_CONFIGURATION('limits depth configuration'),
        READER('reader'),
        TREE_GATE('tree gate'),
        WRITER_CODE_POINT_LIMIT('writer code point limit'),
        WRITER_BYTE_LIMIT('writer byte limit')

        final String description

        RefusalBoundary(String description) {
            this.description = description
        }
    }

    private static final int DEFAULT_CODE_POINTS = JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS
    private static final long OVER_DEFAULT_QUOTED_CODE_POINTS = DEFAULT_CODE_POINTS + 1L
    private static final long DEFAULT_REFUSAL_COLUMN = OVER_DEFAULT_QUOTED_CODE_POINTS
    private static final int DOCUMENT_DEPTH = 4
    private static final int CHUNK_SIZE = 4093
    private static final String PRIVATE_CONTENT = 'private-json-value'
    private static final String QUOTE = '"'
    private static final long SHORT_CODE_POINT_BUDGET = 64
    private static final int SHORT_BYTE_BUDGET = 2
    private static final int FOUR_BYTE_CHARACTER = 0x1F600
    private static final long WIDE_DOCUMENT_CODE_POINTS = DEFAULT_CODE_POINTS + 2L
    private static final int WIDE_DOCUMENT_BYTES = Bytes.MAXIMUM_SIZE + 2

    @Shared private String defaultBoundaryText = PRIVATE_CONTENT + 'a'.repeat(DEFAULT_CODE_POINTS - 1 - PRIVATE_CONTENT.length())
    @Shared private String wideBoundaryText = codePoint(FOUR_BYTE_CHARACTER).repeat(DEFAULT_CODE_POINTS)
    @Shared private byte[] wideDocumentDigest = sha256(utf8(QUOTE + wideBoundaryText + QUOTE))

    def "a raised limit admits the #source document and retains its value when the reader finishes"() {
        given:
        def reader = openReader(defaultBoundaryText, new JsonLimits(OVER_DEFAULT_QUOTED_CODE_POINTS, DOCUMENT_DEPTH), source)
        def cursor = reader.cursor()

        when:
        def available = cursor.next()
        def token = cursor.token()
        def range = cursor.retainValue()
        def noMoreOnlineTokens = !cursor.next()
        def finished = reader.finish()
        def retained = range.cursor()
        def retainedAvailable = retained.next()
        def retainedToken = retained.token()
        def retainedTextMatches = defaultBoundaryText.equals(retained.text())
        def noMoreRetainedTokens = !retained.next()

        then:
        verifyAll {
            available
            token == JsonToken.STRING
            noMoreOnlineTokens
            finished == new JsonReadResult.Accepted()
            retainedAvailable
            retainedToken == JsonToken.STRING
            retainedTextMatches
            noMoreRetainedTokens
        }

        where:
        source << ReaderSource.values()
    }

    def "a reader at the default limit withholds an over-budget root from a #source input"() {
        given:
        def reader = openReader(defaultBoundaryText, new JsonLimits(DOCUMENT_DEPTH), source)
        def cursor = reader.cursor()

        when:
        def published = cursor.next()
        def result = reader.finish()

        then:
        verifyAll {
            !published
            result == new JsonReadResult.Rejected(JsonFailure.TEXT_LENGTH, new LineColumn(1L, DEFAULT_REFUSAL_COLUMN))
            reader.finish() == result
        }

        where:
        source << ReaderSource.values()
    }

    def "a raised tree limit issues a proof for the same root that exceeds the default"() {
        given:
        def root = text(defaultBoundaryText)

        when:
        def result = JsonTreeGate.check(root, new JsonLimits(OVER_DEFAULT_QUOTED_CODE_POINTS, DOCUMENT_DEPTH), [])

        then:
        result instanceof JsonTreeResult.Accepted
        result.proof().root().is(root)
    }

    def "a tree exceeding the default budget returns TEXT_LENGTH without a proof"() {
        given:
        def root = text(defaultBoundaryText)

        when:
        def result = JsonTreeGate.check(root, new JsonLimits(DOCUMENT_DEPTH), [])

        then:
        result == new JsonTreeResult.Rejected(JsonTreeResult.Kind.TEXT_LENGTH, new JsonTreePosition([]))
    }

    def "#writerMode output in #destination mode emits a four-byte document beyond both defaults"() {
        given:
        def digest = Sha256Sink.open()
        def output = byteOutput(destination, digest, WIDE_DOCUMENT_BYTES)
        def expectedSinkDigest = sinkDigest(destination, wideDocumentDigest)

        when:
        def result = write(writerMode, wideBoundaryText, WIDE_DOCUMENT_CODE_POINTS, output)

        then:
        verifyAll {
            result instanceof JsonWriteResult.Written
            result.utf8().size() == WIDE_DOCUMENT_BYTES
            Arrays.equals(digestOf(result.utf8()), wideDocumentDigest)
            Arrays.equals(digest.finish().toArray(), expectedSinkDigest)
        }

        where:
        writerMode << WriterMode.values()
        combined:
        destination << Destination.values()
    }

    def "#writerMode digest-only output hashes a four-byte document beyond both defaults"() {
        given:
        def digest = Sha256Sink.open()

        when:
        def result = write(writerMode, wideBoundaryText, WIDE_DOCUMENT_CODE_POINTS, JsonOutput.digestOnly(digest))

        then:
        verifyAll {
            result == new JsonWriteResult.Digested()
            Arrays.equals(digest.finish().toArray(), wideDocumentDigest)
        }

        where:
        writerMode << WriterMode.values()
    }

    def "the #writerMode default refuses the same over-budget text even with ample carrier space"() {
        given:
        def output = JsonOutput.bytes()

        when:
        def result = write(writerMode, defaultBoundaryText, null, output)

        then:
        result == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)

        where:
        writerMode << WriterMode.values()
    }

    def "a raised code point limit still refuses a four-byte document exceeding the default byte budget"() {
        when:
        def result = JsonWriter.canonical(text(wideBoundaryText), WIDE_DOCUMENT_CODE_POINTS, JsonOutput.bytes())

        then:
        result == new JsonWriteResult.Rejected(JsonWriteResult.Kind.BYTE_LIMIT)
    }

    def "an exact actual-byte cap admits a multibyte value in #destination mode below the code point limit"() {
        given:
        def value = codePoint(FOUR_BYTE_CHARACTER)
        def expectedBytes = utf8(QUOTE + value + QUOTE)
        def digest = Sha256Sink.open()
        def output = byteOutput(destination, digest, expectedBytes.length)
        def expectedSinkDigest = sinkDigest(destination, sha256(expectedBytes))

        when:
        def result = JsonWriter.canonical(text(value), SHORT_CODE_POINT_BUDGET, output)

        then:
        verifyAll {
            result == new JsonWriteResult.Written(Bytes.copyOf(expectedBytes))
            Arrays.equals(digest.finish().toArray(), expectedSinkDigest)
        }

        where:
        destination << Destination.values()
    }

    def "a byte-limited ordinary writer refuses a multibyte chunk, preserves the prefix digest and returns a stable refusal"() {
        given:
        def digest = Sha256Sink.open()
        def output = JsonOutput.bytesAndDigest(digest, SHORT_BYTE_BUDGET)
        def writer = JsonWriter.ordinary(SHORT_CODE_POINT_BUDGET, output)
        def value = codePoint(FOUR_BYTE_CHARACTER) + PRIVATE_CONTENT
        def expectedDigest = sha256(utf8(QUOTE))

        when:
        def admitted = writer.emit(JsonToken.STRING, value)
        def result = writer.finish()
        def repeated = writer.finish()
        def actualDigest = digest.finish().toArray()

        then:
        verifyAll {
            !admitted
            result == new JsonWriteResult.Rejected(JsonWriteResult.Kind.BYTE_LIMIT)
            repeated == result
            Arrays.equals(actualDigest, expectedDigest)
        }
    }

    def "a byte-limited canonical writer refuses a multibyte value below its code point limit without publishing bytes"() {
        given:
        def value = codePoint(FOUR_BYTE_CHARACTER) + PRIVATE_CONTENT

        when:
        def result = JsonWriter.canonical(text(value), SHORT_CODE_POINT_BUDGET, JsonOutput.bytes(SHORT_BYTE_BUDGET))

        then:
        result == new JsonWriteResult.Rejected(JsonWriteResult.Kind.BYTE_LIMIT)
    }

    def "#boundary.description writes one redacted refusal naming the rule and operation"() {
        given:
        def log = new RefusalLog()

        when:
        def result = triggerRefusal(boundary)

        then:
        verifyAll {
            result == expectedResult
            log.recordedOnly(expectedMessage)
        }

        cleanup:
        log?.close()

        where:
        boundary                                 || expectedResult                                                                         | expectedMessage
        RefusalBoundary.CODE_POINT_CONFIGURATION || 'maxWrittenCodePoints out of range'                                                    | 'JSON refused: rule=TEXT_LENGTH operation=limits'
        RefusalBoundary.DEPTH_CONFIGURATION      || 'maxContainerDepth must be nonnegative'                                                | 'JSON refused: rule=NESTING_DEPTH operation=limits'
        RefusalBoundary.READER                   || new JsonReadResult.Rejected(JsonFailure.TEXT_LENGTH, new LineColumn(1L, 2L))           | 'JSON refused: rule=TEXT_LENGTH operation=read'
        RefusalBoundary.TREE_GATE                || new JsonTreeResult.Rejected(JsonTreeResult.Kind.TEXT_LENGTH, new JsonTreePosition([])) | 'JSON refused: rule=TEXT_LENGTH operation=treeCheck'
        RefusalBoundary.WRITER_CODE_POINT_LIMIT  || new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)                         | 'JSON refused: rule=TEXT_LENGTH operation=write'
        RefusalBoundary.WRITER_BYTE_LIMIT        || new JsonWriteResult.Rejected(JsonWriteResult.Kind.BYTE_LIMIT)                          | 'JSON refused: rule=BYTE_LIMIT operation=write'
    }

    private static Object triggerRefusal(RefusalBoundary boundary) {
        return switch (boundary) {
            case RefusalBoundary.CODE_POINT_CONFIGURATION -> limitsFailure(0L, DOCUMENT_DEPTH)
            case RefusalBoundary.DEPTH_CONFIGURATION -> limitsFailure(SHORT_CODE_POINT_BUDGET, -1)
            case RefusalBoundary.READER -> openReader(PRIVATE_CONTENT, shortLimits(), ReaderSource.CHUNKED).finish()
            case RefusalBoundary.TREE_GATE -> JsonTreeGate.check(text(PRIVATE_CONTENT), shortLimits(), [])
            case RefusalBoundary.WRITER_CODE_POINT_LIMIT ->
                JsonWriter.canonical(text(PRIVATE_CONTENT), 1L, JsonOutput.bytes())
            case RefusalBoundary.WRITER_BYTE_LIMIT ->
                JsonWriter.canonical(text(PRIVATE_CONTENT), SHORT_CODE_POINT_BUDGET, JsonOutput.bytes(SHORT_BYTE_BUDGET))
        }
    }

    private static String limitsFailure(long codePoints, int depth) {
        try {
            new JsonLimits(codePoints, depth)
            return null
        } catch (IllegalArgumentException failure) {
            return failure.message
        }
    }

    private static JsonLimits shortLimits() {
        new JsonLimits(1L, DOCUMENT_DEPTH)
    }

    private static JsonOutput byteOutput(Destination destination, Sha256Sink digest, int maximumBytes) {
        switch (destination) {
            case Destination.BYTES -> JsonOutput.bytes(maximumBytes)
            case Destination.BYTES_AND_DIGEST -> JsonOutput.bytesAndDigest(digest, maximumBytes)
        }
    }

    private static byte[] sinkDigest(Destination destination, byte[] documentDigest) {
        switch (destination) {
            case Destination.BYTES -> sha256(new byte[0])
            case Destination.BYTES_AND_DIGEST -> documentDigest
        }
    }

    private static JsonReader openReader(String value, JsonLimits limits, ReaderSource source) {
        def document = utf8(QUOTE + value + QUOTE)
        def bytes = Bytes.copyOf(document)
        switch (source) {
            case ReaderSource.CONTIGUOUS:
                return JsonReader.open(bytes, limits)
            case ReaderSource.CHUNKED:
                return JsonReader.fromChunks(RecordingChunkSource.splitEvery(document, CHUNK_SIZE), bytes, limits)
        }
    }

    private static JsonWriteResult write(WriterMode writerMode, String value, Long codePoints, JsonOutput output) {
        switch (writerMode) {
            case WriterMode.CANONICAL:
                return codePoints == null
                        ? JsonWriter.canonical(text(value), output)
                        : JsonWriter.canonical(text(value), codePoints, output)
            case WriterMode.ORDINARY:
                def writer = codePoints == null ? JsonWriter.ordinary(output) : JsonWriter.ordinary(codePoints, output)
                writer.emit(JsonToken.STRING, value)
                return writer.finish()
        }
    }

    private static byte[] digestOf(Bytes bytes) {
        def digest = MessageDigest.getInstance('SHA-256')
        digest.update(bytes.asReadOnlyBuffer())
        digest.digest()
    }
}
