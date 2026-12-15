package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness.frozen
import static org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness.frozenCall
import static org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness.openIn
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.bytes
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.tool

import org.libprunus.ai.batch.BatchInput
import org.libprunus.ai.batch.BatchPreparation
import org.libprunus.ai.batch.BatchPreparationProblem
import org.libprunus.ai.batch.BatchPreparing
import org.libprunus.ai.catalog.AnswerKind
import org.libprunus.ai.catalog.MediaKind
import org.libprunus.ai.catalog.SchemaFeature
import org.libprunus.ai.catalog.ToolCount
import org.libprunus.ai.client.Preparation
import org.libprunus.ai.client.PreparationProblem
import org.libprunus.ai.identity.BatchId
import org.libprunus.ai.identity.BatchStageId
import org.libprunus.ai.identity.CustomId
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.MediaSamples
import org.libprunus.ai.openai.responses.fixture.ResponsesFixtures
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.protocol.PublishedProtocolProvider
import org.libprunus.ai.reasoning.ReasoningEffort
import org.libprunus.ai.request.*
import org.libprunus.ai.schema.Strictness
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.json.JsonObject
import spock.lang.Specification

class RegisteredRouteFreezeAndSendIntegrationSpec extends Specification {
    private static final int TOO_SMALL_REQUEST_BYTES = 100
    private static final byte[] ALTERED_PNG_HEADER = [0x89, 0x50, 0x4e, 0x48] as byte[]

    private final List<CloudResponsesHarness> harnesses = []

    def cleanup() {
        CloudResponsesHarness.closeAll(harnesses)
    }

    private static CommittedHistory foreignHistory() {
        ResponsesData.historyIssuer().append(CommittedHistory.empty(), CloudResponsesHarness.IDENTITY,
            bytes(groovy.json.JsonOutput.toJson([ResponsesFixtures.message('x')])), 0)
    }

    def 'a registered #delivery route freezes for the registered route and adapter without a submission, then sends the frozen bytes once and never again'() {
        given:
        def harness = openIn(harnesses, delivery: delivery)
        harness.script.then(ResponsesPeerReplies.completed(delivery, ResponsesPeerReplies.envelope(ResponsesFixtures.json([:]) as JsonObject)))

        when:
        def preparation = harness.prepare()

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            frozenCall(preparation)?.decoding()?.route() == harness.route
            frozenCall(preparation)?.description()?.adapter() == ((PublishedProtocolProvider) OpenAi.protocols()).artifact()
            frozenCall(preparation)?.description()?.destination() == ResponsesFixtures.DESTINATION
            harness.peer.requests().empty
        }

        when:
        def first = harness.send(preparation)
        def second = harness.send(preparation)

        then:
        def frozenTypes = frozen(preparation).headers().findAll { it.name().equalsIgnoreCase('Content-Type') }*.value()
        def sent = harness.peer.requests()
        verifyAll {
            first.outcome() instanceof CallOutcome.Answered
            second.outcome() == new CallOutcome.StoppedBeforeHandoff(HandoffStopReason.ADMISSION)
            sent.size() == 1
            sent.first().method() == 'POST'
            sent.first().target() == '/v1/responses'
            sent.first().body() == frozen(preparation).body()
            !frozenTypes.empty
            sent.first().values('Content-Type') == frozenTypes
        }

        where:
        delivery << [Delivery.SINGLE, Delivery.STREAM]
    }

    def 'the #delivery route refuses a request that breaks #condition with the original problem, freezes nothing and sends nothing'() {
        given:
        def harness = openIn([delivery: delivery] + options, harnesses)

        when:
        def preparation = harness.prepare(options)

        then:
        verifyAll {
            preparation == new Preparation.Refused(problem)
            frozen(preparation) == null
            harness.peer.requests().empty
        }

        where:
        [delivery, condition, options, problem] << refusalRows()
    }

    private static List refusalRows() {
        def schema = tool().inputSchema()
        def enumSchema = ResponsesFixtures.json([type: 'object', properties: [tag: [type: 'string', enum: ['red']]],
            required: ['tag'], additionalProperties: false])
        def rows = [
            ['the installed instruction bytes', [instruction: new VersionedText(new InstructionVersion('current'), 'Changed.'),
                installedInstruction: ResponsesFixtures.INSTRUCTION], PreparationProblem.CALL_INVALID],
            ['a history another issuer signed', [history: foreignHistory()], PreparationProblem.HISTORY_UNAVAILABLE],
            ['the registered reasoning efforts', [reasoning: new ReasoningRequest(Optional.of(ReasoningEffort.HIGH), SummarySelection.OMIT)],
                PreparationProblem.CAPABILITY_UNSUPPORTED],
            ['the registered reasoning omission', [mayOmit: false], PreparationProblem.CAPABILITY_UNSUPPORTED],
            ['the registered reasoning summaries', [reasoning: new ReasoningRequest(Optional.empty(), SummarySelection.REQUEST)],
                PreparationProblem.CAPABILITY_UNSUPPORTED],
            ['the registered answer kinds', [answers: Set.of(AnswerKind.TEXT), format: new AnswerFormat.JsonObject()],
                PreparationProblem.CAPABILITY_UNSUPPORTED],
            ['the registered answer strictness', [strictness: Set.of(Strictness.RELAXED), format: new AnswerFormat.JsonSchema(schema, Strictness.STRICT)],
                PreparationProblem.CAPABILITY_UNSUPPORTED],
            ['the registered function selection', [tools: Set.of(ToolCount.SINGLE),
                offer: new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL)], PreparationProblem.CAPABILITY_UNSUPPORTED],
            ['the registered function strictness', [strictness: Set.of(Strictness.RELAXED),
                offer: new ToolOffer.Offered([tool()], ToolSelectionMode.SINGLE)], PreparationProblem.SCHEMA_OR_TOOL_LIMIT],
            ['the final function names being distinct', [offer: new ToolOffer.Offered(
                [tool(name: 'alpha.beta'), tool(name: 'alpha_beta')], ToolSelectionMode.PARALLEL)], PreparationProblem.SCHEMA_OR_TOOL_LIMIT],
            ['the registered media kinds', [mediaKinds: [MediaKind.PDF],
                media: [MediaSamples.media('image/png', MediaSamples.PNG_HEADER)]], PreparationProblem.CAPABILITY_UNSUPPORTED],
            ['the media content digest', [mediaKinds: [MediaKind.PNG],
                media: [MediaSamples.media('image/png', MediaSamples.PNG_HEADER, ALTERED_PNG_HEADER)]],
                PreparationProblem.CALL_INVALID],
            ['the encoded request bound', [transportBytes: TOO_SMALL_REQUEST_BYTES], PreparationProblem.REQUEST_TOO_LARGE],
            ['the schema features the protocol projects', [schemaFeatures: EnumSet.complementOf(EnumSet.of(SchemaFeature.ENUM)),
                format: new AnswerFormat.JsonSchema(enumSchema, Strictness.RELAXED)], PreparationProblem.TRANSPORT_UNREPRESENTABLE]]
        def result = []
        for (delivery in [Delivery.SINGLE, Delivery.STREAM]) {
            for (row in rows) {
                result << [delivery, row[0], row[1], row[2]]
            }
        }
        result
    }

    def 'the ordinary prepare refuses a BATCH delivery as an invalid call'() {
        given:
        def harness = openIn(harnesses, delivery: Delivery.BATCH, batch: true)

        when:
        def preparation = harness.prepare(cache: CacheIntent.DISABLED)

        then:
        verifyAll {
            preparation == new Preparation.Refused(PreparationProblem.CALL_INVALID)
            harness.peer.requests().empty
        }
    }

    def 'the batch client still prepares a valid member as one frozen stage and writes nothing'() {
        given:
        def harness = openIn(harnesses, delivery: Delivery.BATCH, batch: true)

        when:
        def preparing = harness.batches().prepare(preparation([new BatchInput(new CustomId('leaf'), harness.request(cache: CacheIntent.DISABLED))]))

        then:
        verifyAll {
            preparing instanceof BatchPreparing.Prepared
            harness.peer.requests().empty
        }
    }

    def 'the batch client refuses the whole batch for a member that uses #mode'() {
        given:
        def harness = openIn([delivery: Delivery.BATCH, batch: true] + options, harnesses)

        when:
        def preparing = harness.batches().prepare(preparation([
            new BatchInput(new CustomId('valid'), harness.request(cache: CacheIntent.DISABLED)),
            new BatchInput(new CustomId('leaf'), harness.request(options + [cache: CacheIntent.DISABLED]))]))

        then:
        verifyAll {
            preparing == new BatchPreparing.Refused(BatchPreparationProblem.MEMBER_INVALID)
            harness.peer.requests().empty
        }

        where:
        mode          | options
        'a function'  | [offer: new ToolOffer.Offered([tool()], ToolSelectionMode.SINGLE)]
        'search'      | [search: new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All()),
                         offer: new ToolOffer.Offered([], ToolSelectionMode.SINGLE)]
        'a history'   | [history: foreignHistory()]
    }

    private static BatchPreparation preparation(List<BatchInput> members) {
        BatchPreparation.builder().id(new BatchId('batch')).stage(new BatchStageId('upload')).members(members).build()
    }
}
