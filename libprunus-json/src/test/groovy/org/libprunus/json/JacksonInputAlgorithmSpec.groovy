package org.libprunus.json

import static org.libprunus.json.fixture.JsonReaderFixture.drain
import static org.libprunus.json.fixture.JsonReaderFixture.rejection
import static org.libprunus.json.fixture.JsonReaderFixture.utf8
import static org.libprunus.json.fixture.JsonReaderFixture.utf8Bytes

import java.util.UUID
import spock.lang.Specification
import tools.jackson.core.JacksonException
import tools.jackson.core.JsonToken as ParserToken
import tools.jackson.core.exc.StreamConstraintsException

class JacksonInputAlgorithmSpec extends Specification {

    private static final String EMOJI = '😀'
    private static final long BUDGET = 64L
    private static final int DEPTH = 32
    private static final JsonLimits LIMITS = new JsonLimits(BUDGET, DEPTH)

    def "the constraints derived for budget #budget and depth #depth carry exactly the depth plus the refused opener and the lengths derived from the written bound"() {
        when:
        def constraints = JacksonInput.constraints(new JsonLimits(budget, depth))

        then:
        verifyAll {
            constraints.getMaxNestingDepth() == depth + 1
            constraints.getMaxDocumentLength() == 2L * budget
            constraints.getMaxTokenCount() == 2L * budget + 1L
            constraints.getMaxNumberLength() == budget
            constraints.getMaxStringLength() == 2L * budget
            constraints.getMaxNameLength() == 2L * budget
        }

        where:
        budget                                 | depth
        1L                                     | 0
        BUDGET                                 | DEPTH
        JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS | 256
    }

    def "a boundary sized #scenario is parsed to its end through the pinned parser in #chunkSize byte chunks"() {
        given:
        def source = RecordingChunkSource.splitEvery(bytes, chunkSize)
        def parser = JacksonInput.open(new Utf8Reader(source, limits, new ReadOrigins()), limits)

        when:
        def seen = parse(parser)

        then:
        verifyAll {
            seen.tokens.size() == expectedTokens
            seen.texts == expectedTexts
        }

        where:
        [scenario, bytes, limits, expectedTokens, expectedTexts, chunkSize] << boundaryRows()
    }

    def "a container chain two levels beyond the depth bound is stopped by the parser constraint that admits the refused opener"() {
        given:
        def limits = new JsonLimits(BUDGET, 4)
        def parser = JacksonInput.open(
                new Utf8Reader(RecordingChunkSource.of([utf8('[' * 6)]), limits, new ReadOrigins()), limits)

        when:
        parse(parser)

        then:
        thrown(StreamConstraintsException)
    }

    def "the permissive syntax #scenario is not enabled in the pinned parser"() {
        given:
        def parser = JacksonInput.open(
                new Utf8Reader(RecordingChunkSource.of([utf8(text)]), LIMITS, new ReadOrigins()), LIMITS)

        when:
        parse(parser)

        then:
        thrown(JacksonException)

        where:
        scenario                | text
        'a trailing comma'      | '[1,]'
        'a comment'             | '[1/*c*/]'
        'a line comment'        | '[1]//c'
        'single quotes'         | "['a']"
        'an unquoted name'      | '{a:1}'
        'a non numeric number'  | '[NaN]'
        'a leading zero'        | '[01]'
        'a leading plus'        | '[+1]'
        'an unescaped control'  | '["a\tb"]'
        'a bad escape'          | '["\\x"]'
    }

    def "the parser leaves duplicate member names to the module and delivers both of them"() {
        given:
        def parser = JacksonInput.open(
                new Utf8Reader(RecordingChunkSource.of([utf8('{"a":1,"a":2}')]), LIMITS, new ReadOrigins()), LIMITS)

        when:
        def seen = parse(parser)

        then:
        seen.texts == ['a', '1', 'a', '2']
    }

    def "completed names are neither interned nor canonicalized by the parser"() {
        given:
        String unique = 'name-' + UUID.randomUUID()
        String interned = unique.intern()
        def limits = new JsonLimits(1_000L, 4)
        def text = '[{"' + unique + '":1},{"' + unique + '":2}]'
        def parser = JacksonInput.open(
                new Utf8Reader(RecordingChunkSource.of([utf8(text)]), limits, new ReadOrigins()), limits)

        when:
        def names = parse(parser).texts.findAll { it == unique }

        then:
        verifyAll {
            names.size() == 2
            !names[0].is(names[1])
            !names[0].is(interned)
            !names[1].is(interned)
        }
    }

    def "reading every boundary row through the whole reader accepts the exact fit and refuses one more code point at the module's own gate"() {
        given:
        def acceptedReader = JsonReader.fromChunks(RecordingChunkSource.splitEvery(utf8(accepted), 3), utf8Bytes(accepted), limits)
        def refusedReader = JsonReader.fromChunks(RecordingChunkSource.splitEvery(utf8(refused), 3), utf8Bytes(refused), limits)

        when:
        drain(acceptedReader.cursor())
        drain(refusedReader.cursor())
        def acceptedResult = acceptedReader.finish()
        def rejected = rejection(refusedReader.finish())

        then:
        verifyAll {
            acceptedResult == new JsonReadResult.Accepted()
            rejected.kind() == kind
            rejected.position() == new LineColumn(1L, column)
        }

        where:
        scenario          | accepted                                  | refused                                      | limits                    | kind                        | column
        'nesting depth'   | '[' * 8 + ']' * 8                         | '[' * 9 + ']' * 9                            | new JsonLimits(BUDGET, 8) | JsonFailure.NESTING_DEPTH   | 9L
        'document length' | '"' + EMOJI * 62 + '"'                    | '"' + EMOJI * 62 + '" '                      | LIMITS                    | JsonFailure.TEXT_LENGTH     | 65L
        'token count'     | '[' * 32 + ']' * 32                       | '[' * 32 + ']' * 32 + ' '                    | LIMITS                    | JsonFailure.TEXT_LENGTH     | 65L
        'number length'   | '1' * 64                                  | '1' * 65                                     | LIMITS                    | JsonFailure.TEXT_LENGTH     | 65L
        'string length'   | '"' + EMOJI * 62 + '"'                    | '"' + EMOJI * 63 + '"'                       | LIMITS                    | JsonFailure.TEXT_LENGTH     | 65L
        'name length'     | '{"' + EMOJI * 58 + '":0}'                | '{"' + EMOJI * 59 + '":0}'                   | LIMITS                    | JsonFailure.TEXT_LENGTH     | 65L
    }

    private static List<List<Object>> boundaryRows() {
        List<List<Object>> scenarios = [
            ['nesting at the bound', utf8('[' * 8 + ']' * 8), new JsonLimits(BUDGET, 8), 16, []],
            ['dense tokens', utf8('[' * 32 + ']' * 32), LIMITS, 64, []],
            ['short literals', utf8('[' + (['0'] * 31).join(',') + ']'), LIMITS, 33, ['0'] * 31],
            ['number filling the budget', utf8('1' * 64), LIMITS, 1, ['1' * 64]],
            ['string of supplementary characters', utf8('"' + EMOJI * 62 + '"'), LIMITS, 1, [EMOJI * 62]],
            ['name of supplementary characters', utf8('{"' + EMOJI * 58 + '":0}'), LIMITS, 4, [EMOJI * 58, '0']]
        ]
        [scenarios, [1, 5, 4096]].combinations().collect { List<Object> pair ->
            List<Object> scenario = pair[0] as List<Object>
            [scenario[0], scenario[1], scenario[2], scenario[3], scenario[4], pair[1]]
        }
    }

    private static Map<String, List> parse(def parser) {
        List<ParserToken> tokens = []
        List<String> texts = []
        ParserToken token = parser.nextToken()
        while (token != null) {
            tokens << token
            if (token == ParserToken.PROPERTY_NAME || token == ParserToken.VALUE_STRING
                    || token == ParserToken.VALUE_NUMBER_INT || token == ParserToken.VALUE_NUMBER_FLOAT) {
                texts << parser.getString()
            }
            token = parser.nextToken()
        }
        [tokens: tokens, texts: texts]
    }
}
