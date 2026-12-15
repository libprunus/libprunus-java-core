package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import org.libprunus.ai.identity.ProviderItemId
import org.libprunus.ai.identity.ProviderResponseId
import org.libprunus.ai.outcome.AnswerContentIdentity
import org.libprunus.ai.outcome.CitationTitle
import org.libprunus.ai.wire.JsonRecordReader
import spock.lang.Specification
import spock.lang.Timeout

class ResponsesCitationsSpec extends Specification {
    private static final URL = 'https://example.org/'
    private static final MARKER = '([site](' + URL + '))'
    private static final String OTHER = 'https://example.invalid/'
    private static final int LIVENESS_SECONDS = 30

    def "selected JSON field maps escaped and multibyte source bytes to decoded code points and preserves the caller destination decision"() {
        given:
        def raw = '{"body":"🪁\\n' + MARKER + '","note":"unused"}'
        def start = raw.codePointCount(0, raw.indexOf(MARKER))
        def end = start + MARKER.length()
        def item = message(raw)
        item.content.first().annotations = [[type:'url_citation', url:URL, start_index:start, end_index:end]]
        def response = citations(raw, item.content.first().annotations)

        when:
        def facts = response.project(Optional.of(fieldName), ResponsesCitations.Unit.CODE_POINTS,
            { it.text() == URL && permit }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts.size() == 1
            facts.first().content().contentIndex() == 0
            facts.first().citation().url().text() == URL
            facts.first().citation().title().empty
            facts.first().citation().destinationAllowed() == permit
            facts.first().citation().span().map { [it.start(), it.endExclusive()] }.orElse([]) == span
        }

        where:
        fieldName | permit || span
        'body'    | true   || [2, 2 + MARKER.length()]
        'body'    | false  || [2, 2 + MARKER.length()]
        'note'    | false  || []
    }

    def 'a citation keeps its source and title even when its offset unit cannot justify a display span'() {
        given:
        def prefix = '🪁 '
        def raw = prefix + MARKER
        def item = message(raw)
        item.content.first().annotations = [
            [type: 'file_citation', url: URL, start_index: start, end_index: end],
            [type: 'url_citation', url: ' ', start_index: start, end_index: end],
            [type: 'url_citation', url: URL, title: 'Catalog', start_index: start, end_index: end]
        ]
        def completion = citations(raw, item.content.first().annotations)

        when:
        def facts = completion.project(Optional.empty(), unit, { false }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts*.citation()*.url()*.text() == [URL]
            facts*.citation()*.title() == [Optional.of(new CitationTitle('Catalog'))]
            facts*.citation()*.destinationAllowed() == [false]
            facts*.reportedOffsets()*.isPresent() == [offsetsPresent]
            facts.first().citation().span().map { [it.start(), it.endExclusive()] }.orElse([]) == span
        }

        where:
        unit                                | start      | end                    || offsetsPresent | span
        ResponsesCitations.Unit.UTF16       | 3          | 3 + MARKER.length()    || true           | [2, 2 + MARKER.length()]
        ResponsesCitations.Unit.CODE_POINTS | 2          | 2 + MARKER.length()    || true           | [2, 2 + MARKER.length()]
        ResponsesCitations.Unit.UTF16       | 1          | 3 + MARKER.length()    || true           | []
        ResponsesCitations.Unit.UTF16       | 3          | 4 + MARKER.length()    || true           | []
        ResponsesCitations.Unit.UNVERIFIED  | 2          | 2 + MARKER.length()    || true           | []
        ResponsesCitations.Unit.UTF16       | '3'        | 3 + MARKER.length()    || false          | []
        ResponsesCitations.Unit.UTF16       | 3.5        | 3 + MARKER.length()    || false          | []
        ResponsesCitations.Unit.UTF16       | 2147483648L | 3 + MARKER.length()   || false          | []
    }

    def "retains signed reported offsets without suppressing a valid citation they intersect"() {
        given:
        def item = message(MARKER)
        item.content.first().annotations = [[Integer.MIN_VALUE, Integer.MAX_VALUE], [0, MARKER.length()]].collect {
            [type:'url_citation', url:URL, start_index:it[0], end_index:it[1]]
        }
        def result = citations(MARKER, item.content.first().annotations)

        when:
        def facts = result.project(Optional.empty(), ResponsesCitations.Unit.CODE_POINTS,
            { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts.collect { it.reportedOffsets().orElseThrow().start() } == [Integer.MIN_VALUE, 0]
            facts.collect { it.reportedOffsets().orElseThrow().end() } == [Integer.MAX_VALUE, MARKER.length()]
            facts.collect { it.citation().span().present } == [false, true]
        }
    }

    def "overlapping ranges retain both sources without assigning either a display span"() {
        given:
        def raw = 'See ' + MARKER
        def item = message(raw)
        item.content.first().annotations = [4, 5].collect {
            [type:'url_citation', url:URL, start_index:it, end_index:raw.length()]
        }
        def result = citations(raw, item.content.first().annotations)

        when:
        def facts = result.project(Optional.empty(), ResponsesCitations.Unit.CODE_POINTS,
            { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts.size() == 2
            facts*.citation()*.url()*.text() == [URL, URL]
            facts.every { it.citation().span().empty }
        }
    }

    def 'a reported offset yields a display span only for an exact citation marker on the string surface'() {
        given:
        def item = message(source)
        item.content.first().annotations = [[type: 'url_citation', url: destination,
            start_index: rangeStart, end_index: rangeEnd], [type: 'url_citation', url: URL, start_index: 0]]
        def completion = citations(source, item.content.first().annotations)

        when:
        def citations = completion.project(Optional.ofNullable(field), ResponsesCitations.Unit.CODE_POINTS,
            { it.text() == URL }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            citations*.citation()*.url()*.text() == [destination, URL]
            citations*.citation()*.destinationAllowed() == [destination == URL, true]
            citations*.reportedOffsets()*.isPresent() == [true, false]
            citations*.citation()*.span()*.isPresent() == [span, false]
        }

        where:
        source                      | field  | destination | rangeStart | rangeEnd              || span
        MARKER                      | null   | URL         | 0          | MARKER.length()       || true
        MARKER                      | null   | OTHER       | 0          | MARKER.length()       || false
        MARKER                      | null   | URL         | 1          | MARKER.length()       || false
        MARKER                      | null   | URL         | 1          | 1                     || false
        MARKER                      | null   | URL         | 0          | 3                     || false
        '([si]te](' + URL + '))'    | null   | URL         | 0          | MARKER.length() + 1   || false
        '[' + MARKER + ']'           | 'body' | URL         | 1          | MARKER.length() + 1   || false
        '["' + MARKER + '"]'       | 'body' | URL         | 2          | MARKER.length() + 2   || false
        '{"body":0,"text":"' + MARKER + '"}' | 'body' | URL | 18       | MARKER.length() + 18  || false
        '{"body":"' + MARKER + '"}'| 'body' | URL         | 8          | MARKER.length() + 9   || false
        '{"body":"' + MARKER + '"}'| 'body' | URL         | 9          | MARKER.length() + 10  || false
        '([site](https://example.net/))' | null | URL      | 0          | MARKER.length()       || false
    }

    def "annotations reported out of order resolve to their own spans in provider order, sharing a boundary and a supplementary prefix"() {
        given:
        def first = '([one](' + URL + '))'
        def second = '([two](' + OTHER + '))'
        def source = '🪁 ' + first + second
        def shift = unit == ResponsesCitations.Unit.UTF16 ? 1 : 0
        def firstStart = 2 + shift
        def secondStart = firstStart + first.length()
        def citations = citations(source, [
            [type:'url_citation', url:OTHER, start_index:secondStart, end_index:secondStart + second.length()],
            [type:'url_citation', url:URL, start_index:firstStart, end_index:secondStart]])

        when:
        def facts = citations.project(Optional.empty(), unit, { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts*.citation()*.url()*.text() == [OTHER, URL]
            facts*.citation()*.span()*.map { [it.start(), it.endExclusive()] }*.orElse([]) ==
                [[2 + first.length(), 2 + first.length() + second.length()], [2, 2 + first.length()]]
        }

        where:
        unit << [ResponsesCitations.Unit.CODE_POINTS, ResponsesCitations.Unit.UTF16]
    }

    def "an offset inside a surrogate pair gets no span while a valid citation after it keeps one"() {
        given:
        def source = '🪁' + MARKER + '🪁' + MARKER
        def secondStart = 2 + MARKER.length() + 2
        def citations = citations(source, [
            [type:'url_citation', url:URL, start_index:1, end_index:2 + MARKER.length()],
            [type:'url_citation', url:URL, start_index:secondStart, end_index:secondStart + MARKER.length()]])

        when:
        def facts = citations.project(Optional.empty(), ResponsesCitations.Unit.UTF16, { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts*.citation()*.span()*.isPresent() == [false, true]
            facts.last().citation().span().orElseThrow().start() == 1 + MARKER.length() + 1
        }
    }

    def "a repeated range yields no span for either copy and does not disturb a distinct neighbour"() {
        given:
        def source = MARKER + MARKER
        def citations = citations(source, [
            [type:'url_citation', url:URL, start_index:0, end_index:MARKER.length()],
            [type:'url_citation', url:URL, start_index:0, end_index:MARKER.length()],
            [type:'url_citation', url:URL, start_index:MARKER.length(), end_index:2 * MARKER.length()]])

        when:
        def facts = citations.project(Optional.empty(), ResponsesCitations.Unit.CODE_POINTS, { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts*.citation()*.span()*.isPresent() == [false, false, true]
            facts.last().citation().span().orElseThrow().start() == MARKER.length()
        }
    }

    def "several citations in one escaped JSON string field resolve against decoded code points in provider order"() {
        given:
        def first = '([one](' + URL + '))'
        def second = '([two](' + OTHER + '))'
        def raw = '{"body":"🪁\\n' + first + '\\' + 'u00e9' + second + '","note":"x"}'
        def firstStart = raw.codePointCount(0, raw.indexOf(first))
        def secondStart = raw.codePointCount(0, raw.indexOf(second))
        def citations = citations(raw, [
            [type:'url_citation', url:OTHER, start_index:secondStart, end_index:secondStart + second.length()],
            [type:'url_citation', url:URL, start_index:firstStart, end_index:firstStart + first.length()]])

        when:
        def facts = citations.project(Optional.of('body'), ResponsesCitations.Unit.CODE_POINTS, { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts*.citation()*.url()*.text() == [OTHER, URL]
            facts*.citation()*.span()*.map { [it.start(), it.endExclusive()] }*.orElse([]) ==
                [[2 + first.length() + 1, 2 + first.length() + 1 + second.length()], [2, 2 + first.length()]]
        }
    }

    @Timeout(LIVENESS_SECONDS)
    def "an answer with thousands of citations resolves every span within the liveness bound"() {
        given:
        def unitLength = 1 + MARKER.length()
        def source = (0..<count).collect { '🪁' + MARKER }.join()
        def citations = citations(source, (0..<count).collect {
            [type:'url_citation', url:URL, start_index:it * unitLength + 1, end_index:(it + 1) * unitLength]
        })

        when:
        def facts = citations.project(Optional.empty(), ResponsesCitations.Unit.CODE_POINTS, { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts.size() == count
            facts.every { it.citation().span().present }
            facts*.citation()*.span()*.orElseThrow()*.start() == (0..<count).collect { it * unitLength + 1 }
        }

        where:
        count << [100, 6000]
    }

    def "a url citation annotation without a string url is dropped while a valid neighbour is kept"() {
        given:
        def citations = citations(MARKER, [
            [type:'url_citation', title:'Untitled', start_index:0, end_index:MARKER.length()],
            [type:'url_citation', url:42, start_index:0, end_index:MARKER.length()],
            [type:'url_citation', url:URL, start_index:0, end_index:MARKER.length()]])

        when:
        def facts = citations.project(Optional.empty(), ResponsesCitations.Unit.CODE_POINTS, { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts*.citation()*.url()*.text() == [URL]
            facts.first().citation().title().empty
            facts.first().citation().span().present
        }
    }

    def 'an absent or unrecognized annotation kind cannot take a verified range from a URL citation'() {
        given:
        def offsets = [start_index: 0, end_index: MARKER.length()]
        def citations = citations(MARKER, [
            annotation + [url: 'https://example.invalid/'] + offsets,
            [type: 'url_citation', url: URL] + offsets])

        when:
        def facts = citations.project(Optional.empty(), ResponsesCitations.Unit.CODE_POINTS, { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts.size() == 1
            facts.first().citation().url().text() == URL
            facts.first().citation().span().present
        }

        where:
        annotation << [[:], [type: 'annotation_extension']]
    }

    def "a start offset that is not a plain int32 literal is discarded together with the whole offset pair"() {
        given:
        def citations = citations(MARKER, [[type:'url_citation', url:URL, start_index:start, end_index:MARKER.length()]])

        when:
        def facts = citations.project(Optional.empty(), ResponsesCitations.Unit.CODE_POINTS, { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts*.citation()*.url()*.text() == [URL]
            facts*.reportedOffsets()*.isPresent() == [false]
            facts.first().citation().span().empty
        }

        where:
        start << [new BigDecimal('1E+2'), -2147483649L]
    }

    def "a citation whose reported range lies outside the source gets no span even when a field is selected"() {
        given:
        def raw = '{"body":"' + MARKER + '"}'
        def citations = citations(raw, [
            [type:'url_citation', url:URL, start_index:9, end_index:raw.length() + 1],
            [type:'url_citation', url:URL, start_index:9]])

        when:
        def facts = citations.project(Optional.of('body'), ResponsesCitations.Unit.CODE_POINTS, { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts.size() == 2
            facts*.reportedOffsets()*.isPresent() == [true, false]
            facts.every { it.citation().span().empty }
        }
    }

    def "an end offset inside a surrogate pair gets no span while a later valid citation keeps one"() {
        given:
        def source = MARKER + '🪁' + MARKER
        def citations = citations(source, [
            [type:'url_citation', url:URL, start_index:0, end_index:MARKER.length() + 1],
            [type:'url_citation', url:URL, start_index:MARKER.length() + 2, end_index:2 * MARKER.length() + 2]])

        when:
        def facts = citations.project(Optional.empty(), ResponsesCitations.Unit.UTF16, { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts*.citation()*.span()*.isPresent() == [false, true]
            facts.last().citation().span().orElseThrow().start() == MARKER.length() + 1
        }
    }

    def "a selected field yields a span only when both UTF-16 offsets sit on code point boundaries of the raw source"() {
        given:
        def raw = '{"body":"🪁' + MARKER + '🪁"}'
        def citations = citations(raw, [[type:'url_citation', url:URL, start_index:start, end_index:start + MARKER.length() + extra]])

        when:
        def facts = citations.project(Optional.of('body'), ResponsesCitations.Unit.UTF16, { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts.size() == 1
            facts.first().citation().span().map { [it.start(), it.endExclusive()] }.orElse([]) == span
        }

        where:
        start | extra || span
        11    | 0     || [1, 1 + MARKER.length()]
        10    | 1     || []
        11    | 1     || []
    }

    def "a selected field maps an offset after an escape sequence to its decoded position and gives no span to an offset inside the escape"() {
        given:
        def raw = '{"body":"a\\nb' + MARKER + '"}'
        def citations = citations(raw, [[type:'url_citation', url:URL, start_index:start, end_index:end]])

        when:
        def facts = citations.project(Optional.of('body'), ResponsesCitations.Unit.CODE_POINTS, { true }, JsonRecordReader.open(RECEPTION))

        then:
        verifyAll {
            facts.size() == 1
            facts.first().citation().span().map { [it.start(), it.endExclusive()] }.orElse([]) == span
        }

        where:
        start | end                   || span
        13    | 13 + MARKER.length()  || [3, 3 + MARKER.length()]
        11    | 13 + MARKER.length()  || []
        9     | 11                    || []
    }

    private static ResponsesCitations citations(String source, List annotations) {
        new ResponsesCitations(new AnswerContentIdentity(new ProviderResponseId('response'), new ProviderItemId('item'), 0),
            source, json(annotations))
    }
}
