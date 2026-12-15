package org.libprunus.ai.openai.responses.fixture

import static java.nio.charset.StandardCharsets.UTF_8

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.time.Duration
import org.libprunus.ai.catalog.CacheBoundary
import org.libprunus.ai.catalog.CacheMechanism
import org.libprunus.ai.catalog.CacheProfile
import org.libprunus.ai.catalog.CacheReuseControl
import org.libprunus.ai.catalog.CacheUse
import org.libprunus.ai.catalog.CapabilityScope
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.catalog.PhysicalResourceConstraint
import org.libprunus.ai.catalog.Preservation
import org.libprunus.ai.catalog.ProtectedBlockConstraint
import org.libprunus.ai.catalog.ProtectedBlockKind
import org.libprunus.ai.catalog.ProtocolBlockPosition
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.identity.*
import org.libprunus.ai.request.*
import org.libprunus.ai.routing.PhysicalSlot
import org.libprunus.ai.routing.SlotCandidate
import org.libprunus.ai.routing.SlotGeneration
import org.libprunus.ai.routing.SlotMode
import org.libprunus.ai.routing.SlotRegistration
import org.libprunus.ai.routing.SlotTopology
import org.libprunus.ai.schema.Strictness
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.*

final class ResponsesFixtures {
    static final int BUDGET = 8192
    static final String RECORD_TEXT = 'One record'
    static final DESTINATION = new DestinationBinding(new EndpointId('catalog'), new ReceiverId('receiver'), new AccountId('account'))
    static final INSTRUCTION = new VersionedText(new InstructionVersion('current'), 'Use the catalog.')
    static final RECEPTION = ReceptionLimits.builder().recordBytes(BUDGET).records(12).build()

    private ResponsesFixtures() {}

    static Bytes bytes(String text) { Bytes.copyOf(text.getBytes(UTF_8)) }

    static JsonValue json(value) {
        if (value instanceof Map) {
            return new JsonObject(value.collect { key, item -> new JsonMember(key, json(item)) })
        }
        if (value instanceof List) {
            return new JsonArray(value.collect { json(it) })
        }
        if (value instanceof Boolean) {
            return value ? JsonBoolean.TRUE : JsonBoolean.FALSE
        }
        if (value instanceof Number) {
            return new JsonNumber(value.toString())
        }
        value == null ? JsonNull.NULL : new JsonString(value)
    }

    static FunctionTool tool(Map options = [:]) {
        def schema = json([type: 'object', properties: [tag: [type: 'string']], required: ['tag'], additionalProperties: false])
        FunctionTool.builder().reference(new ToolReference(options.name ?: 'lookup', Bytes.copyOf(new byte[32])))
            .description(options.description ?: 'Find a record').inputSchema(schema).outputSchema(options.outputSchema ?: schema)
            .annotations(FunctionTool.Annotations.builder().readOnlyHint(true).openWorldHint(false).build())
            .strictness(options.strictness ?: Strictness.STRICT).origin(FunctionTool.Origin.BUNDLED).build()
    }

    static Generation generation(Map options = [:]) {
        def builder = Generation.builder().instruction(options.instruction ?: INSTRUCTION)
            .versionContext(options.versionContext ?: []).media(options.media ?: []).shared(options.shared ?: [])
            .turn(options.turn ?: []).history(options.history ?: CommittedHistory.empty())
            .format(options.format ?: new AnswerFormat.Text()).tools(options.offer ?: new ToolOffer.AnswerOnly())
            .search(options.search ?: new SearchRequest.Off())
            .reasoning(options.reasoning ?: new ReasoningRequest(Optional.empty(), SummarySelection.OMIT)).maximumOutputTokens(48)
        if (options.runInstructions != null) builder.runInstructions(options.runInstructions)
        builder.build()
    }

    static def registrationFor(OperationRoute route, Map options = [:]) {
        def fixture = new ResponsesRegistration()
        if (options.origin) fixture.origin = URI.create(options.origin)
        fixture.omitted = Optional.ofNullable(options.omit)
        fixture.forcedSearch = options.containsKey('canForceSearch') ? options.canForceSearch : options.search instanceof SearchRequest.Forced
        if (options.containsKey('offlineSearch')) fixture.offlineSearch = Optional.of(options.offlineSearch as boolean)
        if (options.searchDomains) fixture.searchDomains = options.searchDomains
        if (options.schemaFeatures) fixture.schemaFeatures = options.schemaFeatures
        fixture.summaries = options.summaries ?: false
        if (options.answers) fixture.answers = options.answers
        if (options.mediaKinds) fixture.media = options.mediaKinds as Set
        if (options.protocol) fixture.protocol = options.protocol
        if (options.tools) fixture.tools = options.tools
        if (options.strictness) fixture.strictness = options.strictness
        if (options.containsKey('mayOmit')) fixture.mayOmit = options.mayOmit
        if (options.blocks) fixture.protectedBlocks = options.blocks
        if (options.physical) fixture.physical = [physicalSlot(route)]
        if (options.routeCaches) fixture.routeCaches = options.routeCaches
        if (options.processingCache) fixture.processingCache = Optional.of(options.processingCache)
        if (options.transportBytes) fixture.transportBytes = options.transportBytes
        fixture.build(route, options.model ?: ResponsesRegistration.REMOTE_MODEL, DESTINATION, options.reception ?: RECEPTION)
    }

    static ProtectedBlockConstraint protectedBlock(OperationRoute route) {
        ProtectedBlockConstraint.builder().kind(ProtectedBlockKind.THINKING)
            .position(new ProtocolBlockPosition(new ProtocolId('openai-responses'), 'reasoning'))
            .scopes(Set.of(new CapabilityScope(route, Optional.empty()))).required(true)
            .content(Preservation.AS_RECEIVED).signature(Preservation.AS_RECEIVED).build()
    }

    static PhysicalResourceConstraint physicalSlot(OperationRoute route) {
        def candidate = new SlotCandidate(new InstanceId('instance'), new PhysicalSlot(new BackendId('backend'), 1), new SlotGeneration(1L))
        def limit = new SlotRegistration.ExclusiveLimit(Duration.ofSeconds(2), 8, Duration.ofSeconds(2), Bytes.copyOf(new byte[] {69}))
        def registration = SlotRegistration.builder().candidates(Set.of(candidate)).exclusiveLimits([(candidate.physical()): limit]).build()
        def topology = SlotTopology.builder().registration(registration).mode(SlotMode.EXCLUSIVE).candidates([candidate]).build()
        new PhysicalResourceConstraint(new CapabilityScope(route, Optional.empty()), topology)
    }

    static CacheProfile cacheProfile(Set<CacheReuseControl> controls, Set<CacheUse> uses) {
        CacheProfile.builder().mechanism(CacheMechanism.AUTOMATIC).domain(new CacheDomain('automatic')).allowedUses(uses)
            .boundaries(Set.of(CacheBoundary.BASE)).reuseControls(controls).clearControls(Set.of()).build()
    }

    static Map message(String text = RECORD_TEXT) {
        new JsonSlurper().parseText(ResponsesPeerReplies.text(ResponsesPeerReplies.outputMessage('item', text))) as Map
    }

    static Map outputText(String text) {
        new JsonSlurper().parseText(ResponsesPeerReplies.text(ResponsesPeerReplies.outputText(text))) as Map
    }

    static Map envelope(Map changes = [:]) {
        def merged = ResponsesPeerReplies.envelope(json(changes) as JsonObject)
        new JsonSlurper().parseText(ResponsesPeerReplies.text(merged)) as Map
    }

    static String event(int sequence, String type, Map fields) {
        'data: ' + JsonOutput.toJson([sequence_number: sequence, type: type] + fields) + '\n\n'
    }
}
