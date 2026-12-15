package org.libprunus.ai.client

import static org.libprunus.ai.catalog.fixture.CatalogTestData.identity
import static org.libprunus.ai.request.fixture.RequestTestData.offeredTools
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.protocol.SingleCallProjection.OriginalEvidenceReader
import org.libprunus.ai.protocol.SingleCallProjection.OriginalShape
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.request.ToolOffer
import org.libprunus.core.bytes.Bytes
import spock.lang.AutoCleanup
import spock.lang.Specification

class DecodingRestoreRequestIntegrationSpec extends Specification {
    private static final ExchangeId EXCHANGE = new ExchangeId('recorded-exchange')
    private static final Bytes ENCODING = utf8('verified-envelope')
    private static final HistoryReference EARLIER = reference(1)
    private static final HistoryReference LATER = reference(2)

    private enum Change {
        ORIGINAL,
        FORMAT,
        OFFER,
        TOOL_BINDINGS,
        SHORTER_HISTORY,
        REORDERED_HISTORY,
        UNKNOWN_EVIDENCE,
        NULL_EVIDENCE,
        BROKEN_READER,
        INVALID_EVIDENCE,
        WRONG_SHAPE,
        OTHER_MODEL,
        UNREGISTERED_ROUTE,
        TOOLS_OVER_LIMIT,
        HISTORY_OVER_LIMIT
    }

    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def 'restoration binds the pinned shape tool names and ordered history to the authenticated original exchange'() {
        given:
        def offer = offeredTools()
        def format = new AnswerFormat.Text()
        def tools = [read_kite: offer.tools().first().reference()]
        def prior = [EARLIER, LATER]
        def original = new OriginalShape.Generation(format, offer, tools, prior*.digest())
        def reads = []
        def authority = { plan, route, exchange, encoding ->
            reads.add([plan.model().identity(), route, exchange, encoding])
            if (plan.model().identity() != host.identity || route != host.operationRoute ||
                exchange != EXCHANGE || encoding != ENCODING) return OriginalShape.Failure.UNAVAILABLE
            switch (change) {
                case Change.NULL_EVIDENCE -> null
                case Change.BROKEN_READER -> throw new IllegalStateException('Original evidence unavailable')
                case Change.INVALID_EVIDENCE -> OriginalShape.Failure.INVALID
                case Change.WRONG_SHAPE -> new OriginalShape.Reranking(1, 1)
                default -> original
            }
        } as OriginalEvidenceReader
        def bounds = ConstructionBounds.builder().items(2).build()
        def client = host.client(bounds: bounds, decodingEvidence: authority)
        def delivery = change == Change.UNREGISTERED_ROUTE ? Delivery.STREAM : Delivery.SINGLE
        def model = change == Change.OTHER_MODEL ? identity('neighbor', 'original') : host.identity
        def selection = host.request(delivery: delivery, model: model).route()
        def shape = new EffectiveShape.Generation(
            change == Change.FORMAT ? new AnswerFormat.JsonObject() : format,
            change == Change.OFFER ? new ToolOffer.AnswerOnly() : offer)
        def suppliedTools = switch (change) {
            case Change.TOOL_BINDINGS -> [wrong_name: tools.values().first()]
            case Change.TOOLS_OVER_LIMIT -> tools + [second: tools.values().first(), third: tools.values().first()]
            default -> tools
        }
        def history = switch (change) {
            case Change.SHORTER_HISTORY -> [EARLIER]
            case Change.REORDERED_HISTORY -> [LATER, EARLIER]
            case Change.HISTORY_OVER_LIMIT -> prior + reference(3)
            default -> prior
        }
        def encoding = change == Change.UNKNOWN_EVIDENCE ? utf8('unverified-envelope') : ENCODING
        def evidence = new OriginalDecodingEvidence(EXCHANGE, new ProtocolDecodingEvidence(encoding))
        def request = new DecodingRestoreRequest(selection, shape, new DecodingBindings(suppliedTools, history), evidence)

        when:
        def restoration = client.restoreDecoding(request)

        then:
        verifyAll {
            if (problem == null) {
                restoration instanceof DecodingRestoration.Restored
                restoration.decoding().route() == host.operationRoute
                restoration.decoding().shape() == new EffectiveShape.Generation(format, offer)
                restoration.decoding().tools() == tools
                restoration.decoding().history() == prior
            } else {
                restoration == new DecodingRestoration.Refused(problem)
            }
            reads == (checked ? [[host.identity, host.operationRoute, EXCHANGE, encoding]] : [])
            host.peer.requests().empty
        }

        where:
        change                   || checked | problem
        Change.ORIGINAL          || true    | null
        Change.FORMAT            || true    | PreparationProblem.CALL_INVALID
        Change.OFFER             || true    | PreparationProblem.CALL_INVALID
        Change.TOOL_BINDINGS     || true    | PreparationProblem.CALL_INVALID
        Change.SHORTER_HISTORY   || true    | PreparationProblem.CALL_INVALID
        Change.REORDERED_HISTORY || true    | PreparationProblem.CALL_INVALID
        Change.UNKNOWN_EVIDENCE  || true    | PreparationProblem.HISTORY_UNAVAILABLE
        Change.NULL_EVIDENCE     || true    | PreparationProblem.HISTORY_UNAVAILABLE
        Change.BROKEN_READER      || true    | PreparationProblem.HISTORY_UNAVAILABLE
        Change.INVALID_EVIDENCE  || true    | PreparationProblem.CALL_INVALID
        Change.WRONG_SHAPE       || true    | PreparationProblem.CALL_INVALID
        Change.OTHER_MODEL       || false   | PreparationProblem.HISTORY_UNAVAILABLE
        Change.UNREGISTERED_ROUTE || false  | PreparationProblem.CALL_INVALID
        Change.TOOLS_OVER_LIMIT   || false  | PreparationProblem.CALL_INVALID
        Change.HISTORY_OVER_LIMIT || false  | PreparationProblem.CALL_INVALID
    }

    private static HistoryReference reference(int marker) {
        byte[] digest = new byte[32]
        digest[0] = (byte) marker
        new HistoryReference(Bytes.copyOf(digest))
    }
}
