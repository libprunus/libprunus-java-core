package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.envelope
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.*

import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.client.fixture.PeerBody
import org.libprunus.ai.client.fixture.PeerGate
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.clock.CancellationSource
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.ObserverBehavior
import org.libprunus.ai.openai.responses.fixture.PreviewRecorder
import org.libprunus.ai.openai.responses.fixture.ResponsesFixtures
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.openai.responses.fixture.SearchRecorder
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.ExecutedAnswer
import org.libprunus.ai.outcome.ObservationProblem
import org.libprunus.ai.outcome.ReportedUrl
import org.libprunus.ai.outcome.SearchAction
import org.libprunus.ai.outcome.SearchCompleteness
import org.libprunus.ai.outcome.SearchExecution
import org.libprunus.ai.outcome.SearchIncompleteReason
import org.libprunus.ai.outcome.SearchPattern
import org.libprunus.ai.outcome.SearchSource
import org.libprunus.ai.request.SearchRequest
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.ai.usage.Dimension
import org.libprunus.ai.usage.Quantity
import org.libprunus.json.JsonObject
import spock.lang.Specification

class ResponsesSearchActionIntegrationSpec extends Specification {
    private static final String TARGET = EXAMPLE_URL
    private static final String SEARCH_ID = 'lookup'
    private static final SearchPattern PATTERN = new SearchPattern('wind')
    private static final Map REQUEST = [offer: new ToolOffer.Offered([], ToolSelectionMode.SINGLE),
        search: new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All())]
    private static final Set NO_REASONS = Set.of()
    private static final Set UNKNOWN_FIELDS_MISSING = Set.of(SearchIncompleteReason.FIELDS_MISSING, SearchIncompleteReason.ACTION_UNRECOGNIZED)
    private static final List ACTION_CASES = [
        [[action: [type: 'find_in_page', url: TARGET, pattern: 'wind']], new SearchAction.Find(new ReportedUrl.Value(TARGET), PATTERN), NO_REASONS, SearchExecution.EXECUTED],
        [[action: [type: 'find_in_page', pattern: 'wind']], new SearchAction.Find(new ReportedUrl.Absent(), PATTERN), Set.of(SearchIncompleteReason.FIELDS_MISSING), SearchExecution.EXECUTED],
        [[action: [type: 'find_in_page', url: null, pattern: 'wind']], new SearchAction.Find(new ReportedUrl.Null(), PATTERN), Set.of(SearchIncompleteReason.FIELDS_MISSING), SearchExecution.EXECUTED],
        [[action: [type: 'open_page', url: TARGET]], new SearchAction.Open(new ReportedUrl.Value(TARGET)), NO_REASONS, SearchExecution.EXECUTED],
        [[action: [type: 'open_page']], new SearchAction.Open(new ReportedUrl.Absent()), Set.of(SearchIncompleteReason.FIELDS_MISSING), SearchExecution.EXECUTED],
        [[action: [type: 'open_page', url: null]], new SearchAction.Open(new ReportedUrl.Null()), Set.of(SearchIncompleteReason.FIELDS_MISSING), SearchExecution.EXECUTED],
        [[action: [type: 'search', queries: ['kite', 'balloon'], query: 'kite', sources: [[type: 'url', url: TARGET]]]],
            new SearchAction.Search(['kite', 'balloon'], Optional.of('kite'), [new SearchSource('url', new ReportedUrl.Value(TARGET))]), NO_REASONS, SearchExecution.EXECUTED],
        [[action: [type: 'search', query: 'kite', sources: [[type: 'url']]]],
            new SearchAction.Search([], Optional.of('kite'), [new SearchSource('url', new ReportedUrl.Absent())]), NO_REASONS, SearchExecution.EXECUTED],
        [[action: [type: 'find_in_page', url: TARGET]], new SearchAction.Unknown(), UNKNOWN_FIELDS_MISSING, SearchExecution.UNVERIFIED],
        [[:], new SearchAction.Unknown(), Set.of(SearchIncompleteReason.ACTION_MISSING), SearchExecution.UNVERIFIED],
        [[action: [type: 'other']], new SearchAction.Unknown(), Set.of(SearchIncompleteReason.ACTION_UNRECOGNIZED), SearchExecution.UNVERIFIED],
        [[action: [type: 'search', queries: 'kite']], new SearchAction.Unknown(), UNKNOWN_FIELDS_MISSING, SearchExecution.UNVERIFIED]
    ]
    private static final int ONE_OBSERVATION = 1
    private static final int FIRST_DELTA_ROW_COUNT = 4
    private static final int FIRST_SIGHT_AND_REPLACEMENT = 2
    private static final int RECORDS_BEFORE_THE_LIMIT = 2
    private static final SearchAction KITE_SEARCH = new SearchAction.Search([], Optional.of('kite'), [])
    private enum Lost { CLEAN_END_WITHOUT_TERMINAL, CONNECTION_LOST, RECEIVE_LIMIT_AFTER_THE_ACTION }

    private CloudResponsesHarness host
    private PeerGate searchGate
    private Thread canceller

    def cleanup() {
        try {
            searchGate?.open()
            if (canceller != null) {
                canceller.interrupt()
                assert canceller.join(ClientWindow.WAIT): 'Stopping the stream canceller'
            }
        } finally {
            host?.close()
        }
    }

    def 'a #delivery terminal exposes each provable search action with its reported field presence: #properties'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(ResponsesPeerReplies.completed(delivery,
            ResponsesFixtures.json(reply(output: [searchItem(SEARCH_ID, properties), message()])) as JsonObject))

        when:
        def result = host.prepareAndSend(REQUEST)
        def observation = result.outcome().evidence().search().find()

        then:
        verifyAll {
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text('One record'))
            result.outcome().evidence().search().size() == 1
            observation.identity().item().text() == SEARCH_ID
            observation.action() == action
            observation.reasons() == reasons
            result.outcome().evidence().searchExecution() == Optional.of(execution)
        }

        where:
        [delivery, properties, action, reasons, execution] << cross(DELIVERIES, ACTION_CASES)
    }

    def 'a stream that never delivers its terminal still reports the in-bounds action to the observer and the outcome: #lost'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        def wire = sse(rows(lost))
        host.script.then(lost == Lost.CONNECTION_LOST
            ? PeerReply.interrupted('text/event-stream', [ResponsesFixtures.bytes(wire)]) : PeerReply.events(wire))
        def search = new SearchRecorder()

        when:
        def result = host.prepareAndSend(REQUEST, [search: search])
        def delivered = search.await(ONE_OBSERVATION)

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Uncertain
            result.outcome().evidence().search()*.action() == [KITE_SEARCH]
            delivered*.action() == [KITE_SEARCH]
            result.outcome().evidence().searchExecution() == Optional.of(SearchExecution.UNVERIFIED)
            result.outcome().evidence().usage().quantity(Dimension.SEARCH) instanceof Quantity.Unreported
            host.peer.requests().size() == 1
        }

        where:
        lost << [Lost.CLEAN_END_WITHOUT_TERMINAL, Lost.CONNECTION_LOST]
    }

    def 'a receive limit after the action keeps the in-bounds action and reports the limit'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM, reception: limits(RECORDS_BEFORE_THE_LIMIT))
        host.script.then(PeerReply.events(sse(rows(Lost.RECEIVE_LIMIT_AFTER_THE_ACTION))))
        def search = new SearchRecorder()

        when:
        def result = host.prepareAndSend(REQUEST, [search: search])
        def delivered = search.await(ONE_OBSERVATION)

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Uncertain
            result.outcome().evidence().search()*.action() == [KITE_SEARCH]
            delivered*.action() == [KITE_SEARCH]
            result.outcome().evidence().searchExecution() == Optional.of(SearchExecution.UNVERIFIED)
            result.outcome().evidence().transport().problems().contains(ObservationProblem.RECEIVE_LIMIT)
        }
    }

    def 'a completed action replaces its incomplete first sight across event sequences and the outcome carries it once'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        def partial = searchItem(SEARCH_ID, [action: [type: 'find_in_page', pattern: 'wind']])
        def whole = searchItem(SEARCH_ID, [action: [type: 'find_in_page', pattern: 'wind', url: TARGET]])
        host.script.then(PeerReply.events(sse([
            ['response.created', [response: envelope(status: 'in_progress', output: [])]],
            ['response.output_item.done', [output_index: 0, item: partial]],
            ['response.output_item.done', [output_index: 0, item: partial]],
            ['response.output_item.done', [output_index: 0, item: whole]],
            ['response.completed', [response: reply(output: [whole, message()])]]
        ])))
        def search = new SearchRecorder()

        when:
        def result = host.prepareAndSend(REQUEST, [search: search])
        def delivered = search.await(FIRST_SIGHT_AND_REPLACEMENT)

        then:
        verifyAll {
            delivered*.reasons() == [Set.of(SearchIncompleteReason.FIELDS_MISSING), Set.of()]
            result.outcome().evidence().search()*.reasons() == [Set.of()]
            result.outcome().evidence().search()*.action() == [new SearchAction.Find(new ReportedUrl.Value(TARGET), PATTERN)]
            result.outcome().evidence().searchExecution() == Optional.of(SearchExecution.EXECUTED)
            search.pending() == 0
        }
    }

    def 'a conflicting revision of an action marks it conflicting and makes the call-level search state unverified'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        def first = searchItem(SEARCH_ID, [action: [type: 'find_in_page', pattern: 'wind', url: TARGET]])
        def changed = searchItem(SEARCH_ID, [action: [type: 'find_in_page', pattern: 'rain', url: TARGET]])
        host.script.then(PeerReply.events(sse([
            ['response.created', [response: envelope(status: 'in_progress', output: [])]],
            ['response.output_item.done', [output_index: 0, item: first]],
            ['response.output_item.done', [output_index: 0, item: changed]],
            ['response.completed', [response: reply(output: [first, message()])]]
        ])))

        when:
        def result = host.prepareAndSend(REQUEST)

        then:
        verifyAll {
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text('One record'))
            result.outcome().evidence().search()*.completeness() == [SearchCompleteness.CONFLICT]
            result.outcome().evidence().search()*.reasons() == [Set.of(SearchIncompleteReason.ITEM_CONFLICT)]
            result.outcome().evidence().searchExecution() == Optional.of(SearchExecution.UNVERIFIED)
        }
    }

    def 'a search observer that leaves cannot change the outcome or cause a second dispatch'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        def item = searchItem(SEARCH_ID, [action: [type: 'search', query: 'kite']])
        host.script.then(PeerReply.events(sse([
            ['response.created', [response: envelope(status: 'in_progress', output: [])]],
            ['response.output_item.done', [output_index: 0, item: item]],
            ['response.completed', [response: reply(output: [item, message()])]]
        ])))
        def search = new SearchRecorder(ObserverBehavior.LEAVES_ON_FIRST_OBSERVATION)

        when:
        def result = host.prepareAndSend(REQUEST, [search: search])
        search.await(ONE_OBSERVATION)

        then:
        verifyAll {
            result.outcome().answer() == new ExecutedAnswer.Candidate(new Answer.Text('One record'))
            result.outcome().evidence().search()*.action() == [new SearchAction.Search([], Optional.of('kite'), [])]
            result.outcome().evidence().searchExecution() == Optional.of(SearchExecution.EXECUTED)
            host.peer.requests().size() == 1
        }
    }

    def 'cancelling a stream after its first released delta settles unknown, keeps the in-bounds action and sends no second request'() {
        given:
        host = new CloudResponsesHarness(delivery: Delivery.STREAM)
        searchGate = new PeerGate()
        host.script.then(PeerReply.gated(searchGate).mediaType('text/event-stream')
            .before([ResponsesFixtures.bytes(sse(rowsUntilFirstDelta()))]).after([ResponsesFixtures.bytes(searchFrame())])
            .ending(PeerBody.Ending.HOLD_UNTIL_CLIENT_CLOSES).build())
        def cancellation = CancellationSource.create()
        def preview = new PreviewRecorder()
        def search = new SearchRecorder()
        def delivered = []
        canceller = Thread.start {
            try {
                preview.awaitRelease()
                searchGate.open()
                delivered.addAll(search.await(ONE_OBSERVATION))
                cancellation.cancel()
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt()
            }
        }

        when:
        def result = host.prepareAndSend(REQUEST, [preview: preview.options(), search: search, cancellation: cancellation.signal()])
        assert canceller.join(ClientWindow.WAIT): 'Waiting for the stream canceller'

        then:
        verifyAll {
            !canceller.alive
            preview.releasedText() == 'North '
            result.outcome() instanceof CallOutcome.Uncertain
            result.outcome().evidence().search()*.action() == [KITE_SEARCH]
            delivered*.action() == [KITE_SEARCH]
            result.outcome().evidence().searchExecution() == Optional.of(SearchExecution.UNVERIFIED)
            !(result.outcome() instanceof CallOutcome.Answered)
            host.peer.requests().size() == 1
        }
    }

    private static List rowsUntilFirstDelta() {
        completedRows(['North ']).take(FIRST_DELTA_ROW_COUNT)
    }

    /** Sent only after the delta was released: a frame about another item stops the preview and discards unreleased text. */
    private static String searchFrame() {
        sse([['response.output_item.done', [output_index: 1, item: searchItem(SEARCH_ID, [action: [type: 'search', query: 'kite']])],
            FIRST_DELTA_ROW_COUNT]])
    }

    private static List rows(Lost lost) {
        def action = searchItem(SEARCH_ID, [action: [type: 'search', query: 'kite']])
        def rows = [
            ['response.created', [response: envelope(status: 'in_progress', output: [])]],
            ['response.output_item.done', [output_index: 0, item: action]]
        ]
        if (lost == Lost.RECEIVE_LIMIT_AFTER_THE_ACTION) {
            rows.add(['response.in_progress', [response: envelope(status: 'in_progress', output: [])]])
        }
        rows
    }
}
