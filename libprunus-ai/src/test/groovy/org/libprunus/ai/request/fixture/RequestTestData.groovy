package org.libprunus.ai.request.fixture

import static org.libprunus.ai.identity.fixture.IdentityTestData.model

import java.nio.charset.StandardCharsets
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.request.CacheIntent
import org.libprunus.ai.request.CallRequest
import org.libprunus.ai.request.CommittedHistory
import org.libprunus.ai.request.FunctionTool
import org.libprunus.ai.request.Generation
import org.libprunus.ai.request.InlineMedia
import org.libprunus.ai.request.InstructionBindings
import org.libprunus.ai.request.InstructionVersion
import org.libprunus.ai.request.MediaType
import org.libprunus.ai.request.ReasoningRequest
import org.libprunus.ai.request.Reranking
import org.libprunus.ai.request.RouteSelection
import org.libprunus.ai.request.SearchRequest
import org.libprunus.ai.request.SummarySelection
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolReference
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.request.VersionedText
import org.libprunus.ai.schema.Strictness
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonObject

final class RequestTestData {
    static final int MAXIMUM_ITEMS = ConstructionBounds.PROFILE.items()
    static final int DIGEST_BYTES = 32

    static final String WIRE_TEXT = 'Café 🪁\r\n'
    static final String UNPAIRED_HIGH_SURROGATE = String.valueOf((char) 0xD800)
    static final String UNPAIRED_LOW_SURROGATE = String.valueOf((char) 0xDC00)

    static Bytes utf8(String value) {
        Bytes.copyOf(value.getBytes(StandardCharsets.UTF_8))
    }

    static InlineMedia.Builder mediaBuilder(Map fields = [:]) {
        def values = [
            type: new MediaType('image/png'), content: Bytes.copyOf([1, 2] as byte[]),
            contentHash: Bytes.copyOf(new byte[DIGEST_BYTES])
        ] + fields
        InlineMedia.builder().type(values.type).content(values.content).contentHash(values.contentHash)
    }

    static FunctionTool.Builder toolBuilder(Map fields = [:]) {
        def values = [
            reference: new ToolReference('read-kite', Bytes.copyOf(new byte[DIGEST_BYTES])),
            description: 'Read kite inventory',
            inputSchema: new JsonObject([]), outputSchema: new JsonObject([]),
            strictness: Strictness.STRICT, origin: FunctionTool.Origin.BUNDLED
        ] + fields
        def builder = values.containsKey('bounds') ? FunctionTool.builder(values.bounds) : FunctionTool.builder()
        def hints = values.containsKey('annotations') ? values.annotations :
            annotationsBuilder().build()
        builder.reference(values.reference).description(values.description)
            .inputSchema(values.inputSchema).outputSchema(values.outputSchema)
            .strictness(values.strictness).annotations(hints).origin(values.origin)
    }

    static FunctionTool.Annotations.Builder annotationsBuilder(boolean readOnly = true, boolean openWorld = false) {
        FunctionTool.Annotations.builder().readOnlyHint(readOnly).openWorldHint(openWorld)
    }

    static RouteSelection.Builder routeSelectionBuilder() {
        RouteSelection.builder()
            .model(model())
            .processing(new ProcessingId('single-kite')).delivery(Delivery.SINGLE)
    }

    static CallRequest.Builder callRequestBuilder() {
        CallRequest.builder().route(routeSelectionBuilder().build()).input(generationBuilder().build())
            .cache(CacheIntent.DISABLED)
    }

    static InstructionBindings instructionBindings(Map fields = [:]) {
        def values = [entries: [], bounds: ConstructionBounds.PROFILE] + fields
        InstructionBindings.of(values.entries, values.bounds)
    }

    static ToolOffer.Offered offeredTools(Map fields = [:]) {
        def values = [tools: [toolBuilder().build()], selection: ToolSelectionMode.SINGLE] + fields
        new ToolOffer.Offered(values.tools, values.selection)
    }

    static ToolOffer.Offered boundedOfferedTools(Map fields, ConstructionBounds bounds) {
        def values = [tools: [toolBuilder().build()], selection: ToolSelectionMode.SINGLE] + fields
        new ToolOffer.Offered(values.tools, values.selection, bounds)
    }

    static Generation.Builder generationBuilder(Map fields = [:], ConstructionEntryPoint entry = ConstructionEntryPoint.DEFAULT,
                                                 ConstructionBounds bounds = ConstructionBounds.PROFILE) {
        def values = [
            instruction: new VersionedText(new InstructionVersion('kites/system/1'), 'List the kites.'),
            versionContext: [], media: [], shared: [], turn: [],
            format: new AnswerFormat.Text(), tools: new ToolOffer.AnswerOnly(),
            search: new SearchRequest.Off(), reasoning: new ReasoningRequest(Optional.empty(), SummarySelection.OMIT),
            maximumOutputTokens: 1
        ] + fields
        def builder = entry.invoke({ Generation.builder() }, { Generation.builder(bounds) })
        def history = values.containsKey('history') ? values.history : CommittedHistory.empty()
        builder.instruction(values.instruction).versionContext(values.versionContext).media(values.media)
            .shared(values.shared).turn(values.turn).history(history)
            .format(values.format).tools(values.tools).search(values.search).reasoning(values.reasoning)
            .maximumOutputTokens(values.maximumOutputTokens)
        if (values.containsKey('runInstructions')) {
            builder.runInstructions(values.runInstructions)
        }
        builder
    }
    static Reranking reranking(Map fields = [:], ConstructionEntryPoint entry = ConstructionEntryPoint.DEFAULT,
                                 ConstructionBounds bounds = ConstructionBounds.PROFILE) {
        def supplied = [query: 'kite inventory', documents: ['north', 'south'], limit: 1] + fields
        entry.invoke(
            { new Reranking(supplied.query, supplied.documents, supplied.limit) },
            { new Reranking(supplied.query, supplied.documents, supplied.limit, bounds) }
        )
    }
}
