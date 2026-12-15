package org.libprunus.ai.outcome

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE_NUMBER

import org.libprunus.ai.identity.ProviderItemId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.outcome.fixture.OutcomeFacts
import spock.lang.Specification

class AnswerCitationSpec extends Specification {

    def "answer citation retains source and raw offsets with independent destination decision and verified span"() {
        given:
        def log = new RefusalLogCapture(AnswerCitation.packageName)
        def response = OutcomeFacts.responseId()
        def item = new ProviderItemId('answer-item')
        def content = new AnswerContentIdentity(response, item, 2)
        def url = new ReportedUrl.Value('https://example.invalid/harbor?place=%2f')

        when:
        def raw = ReportedCitationOffsets.builder().start(17).end(-1).build()
        def answer = new AnswerCitation(content, Optional.of(raw), new SearchCitation(url, title, allowed, span))

        then:
        verifyAll {
            answer.content() == content
            answer.reportedOffsets().get().start() == 17
            answer.reportedOffsets().get().end() == -1
            answer.citation().url().text() == 'https://example.invalid/harbor?place=%2f'
            answer.citation().title().map { it.text() } == expectedTitle
            answer.citation().destinationAllowed() == allowed
            answer.citation().span().map { [it.start(), it.endExclusive()] } ==
                    expectedSpan
        }
        log.events.isEmpty()

        cleanup:
        log?.close()

        where:
        [[span, expectedSpan], allowed, [title, expectedTitle]] << [
            [[Optional.empty(), Optional.empty()],
             [Optional.of(CitationSpan.builder().start(0).endExclusive(3).build()), Optional.of([0, 3])]],
            [false, true],
            [[Optional.empty(), Optional.empty()], [Optional.of(new CitationTitle('Harbor charts')), Optional.of('Harbor charts')]]
        ].combinations()
    }

    def "source content cannot have a negative index"() {
        given:
        def response = OutcomeFacts.responseId()
        def item = new ProviderItemId('answer-item')

        when:
        new AnswerContentIdentity(response, item, -1)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Content index must be nonnegative'
    }

    def "verified spans refuse negative empty and reversed ranges"() {
        given:

        when:
        CitationSpan.builder().start(start).endExclusive(end).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid citation span'

        where:
        start | end
        -1    | 3
        0     | 0
        3     | 2
    }

    def "a content index of #index refuses and logs one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(CitationSpan.packageName)

        when:
        new AnswerContentIdentity(OutcomeFacts.responseId(), new ProviderItemId(PROBE), index)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Content index must be nonnegative'
        log.assertRefusal(RefusalRule.NONNEGATIVE.label(), 'content index')

        cleanup:
        log?.close()

        where:
        index << [-1, Integer.MIN_VALUE]
    }

    def "citation span refuses #scenario with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(CitationSpan.packageName)
        def builder = CitationSpan.builder().start(start)
        if (end != null) {
            builder.endExclusive(end)
        }

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule.label(), 'citation span', PROBE_NUMBER.toString())

        cleanup:
        log?.close()

        where:
        scenario           | start          | end           || rule               | message
        'missing endpoint' | PROBE_NUMBER  | null          || RefusalRule.REQUIRED | 'Citation span endpoints are required'
        'negative start'   | -PROBE_NUMBER | 1             || RefusalRule.RANGE    | 'Invalid citation span'
        'empty span'       | PROBE_NUMBER  | PROBE_NUMBER || RefusalRule.RANGE    | 'Invalid citation span'
        'reversed span'    | PROBE_NUMBER  | 1             || RefusalRule.RANGE    | 'Invalid citation span'
    }

    def "reported offsets refuse a missing endpoint with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(ReportedCitationOffsets.packageName)

        when:
        ReportedCitationOffsets.builder().start(PROBE_NUMBER).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Reported citation offsets are required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'reported citation offsets', PROBE_NUMBER.toString())

        cleanup:
        log?.close()
    }

    def "valid citation span preserves its endpoints without a refusal event"() {
        given:
        def log = new RefusalLogCapture(CitationSpan.packageName)

        when:
        def span = CitationSpan.builder().start(PROBE_NUMBER).endExclusive(PROBE_NUMBER + 1).build()

        then:
        span.start() == PROBE_NUMBER
        span.endExclusive() == PROBE_NUMBER + 1
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def 'citation equality retains changes to either endpoint in the reported and verified positions'() {
        given:
        def originalSpan = CitationSpan.builder().start(0).endExclusive(3).build()
        def originalOffsets = ReportedCitationOffsets.builder().start(0).end(3).build()
        def span = CitationSpan.builder().start(start).endExclusive(end).build()
        def offsets = ReportedCitationOffsets.builder().start(start).end(end).build()

        when:
        def verified = [originalSpan, span].toSet()
        def reported = [originalOffsets, offsets].toSet()

        then:
        verifyAll {
            verified.size() == count
            reported.size() == count
            originalSpan.equals(span) == (count == 1)
            originalOffsets.equals(offsets) == (count == 1)
            !span.equals(offsets)
            !offsets.equals(span)
        }

        where:
        start | end || count
        0     | 3   || 1
        1     | 3   || 2
        0     | 4   || 2
    }
}
