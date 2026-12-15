package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness.body
import static org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness.frozen
import static org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness.openIn
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.tool
import static org.libprunus.ai.openai.responses.fixture.ResponsesRegistration.REMOTE_MODEL

import org.libprunus.ai.catalog.MediaKind
import org.libprunus.ai.client.Preparation
import org.libprunus.ai.client.PreparationProblem
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.MediaSamples
import org.libprunus.ai.openai.responses.fixture.ResponsesFixtures
import org.libprunus.ai.request.*
import org.libprunus.ai.schema.Strictness
import org.libprunus.ai.wire.HttpMethod
import org.libprunus.json.JsonString
import spock.lang.Specification

class ResponsesRequestBodyIntegrationSpec extends Specification {
    private static final Map SCHEMA_PROPERTIES = [tag: [type: 'string']]
    private static final List SCHEMA_REQUIRED = ['tag']
    private static final String LOOKUP_DESCRIPTION = 'Find a record\n{"openWorldHint":false,"readOnlyHint":true}'
    private static final NamedValue BINDING = new NamedValue('entry', new JsonString('Café'))
    private static final String BINDING_TEXT = '{"name":"entry","value":"Café"}'
    private static final String INSTRUCTION_TEXT = 'Use the catalog.'
    private static final String RUN_TEXT = 'Read the current heading.'
    private static final int REPEATED_CHARACTERS = 200
    private static final int UNMEASURED_BOUND = 4096
    private static final int ONE_BYTE = 1

    private final List<CloudResponsesHarness> harnesses = []

    def cleanup() {
        CloudResponsesHarness.closeAll(harnesses)
    }

    def 'the #delivery body names the remote model and output bound, disables truncation, omits context management and streams only on STREAM'() {
        given:
        def harness = openIn(harnesses, delivery: delivery)

        when:
        def preparation = harness.prepare()
        def wire = body(preparation)

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            frozen(preparation)?.path() == '/v1/responses'
            frozen(preparation)?.method() == HttpMethod.POST
            wire.model == REMOTE_MODEL
            wire.max_output_tokens == 48
            wire.truncation == 'disabled'
            !wire.containsKey('context_management')
            wire.subMap(['stream']) == streamMember
        }

        where:
        delivery        | streamMember
        Delivery.SINGLE | [:]
        Delivery.STREAM | [stream: true]
    }

    def 'a store choice of #store is projected as given and an omitted choice writes no store member'() {
        given:
        def harness = openIn(harnesses)

        when:
        def preparation = harness.prepare(store: store)
        def wire = body(preparation)

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            wire.subMap(['store']) == storeMember
        }

        where:
        store | storeMember
        null  | [:]
        true  | [store: true]
        false | [store: false]
    }

    def 'the fixed instruction with #label keeps its exact text as the first developer message'() {
        given:
        def instruction = new VersionedText(new InstructionVersion('current'), text)
        def harness = openIn(harnesses, instruction: instruction)

        when:
        def preparation = harness.prepare(instruction: instruction)
        def wire = body(preparation)

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            wire.input?.first() == [role: 'developer', content: [[type: 'input_text', text: text]]]
            wire.input*.role == ['developer', 'user']
        }

        where:
        label                    | text
        'a line feed'            | 'Line one\nLine two'
        'a carriage return pair' | 'Line one\r\nLine two'
        'a lone carriage return' | 'Line one\rLine two'
        'a non-BMP character'    | 'Kite 🪁 and café'
        'a trailing line feed'   | 'Ends with a break\n'
    }

    def 'an empty turn writes the empty object as its user text'() {
        given:
        def harness = openIn(harnesses)

        when:
        def preparation = harness.prepare()
        def wire = body(preparation)

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            wire.input*.role == ['developer', 'user']
            wire.input?.last()?.content == [[type: 'input_text', text: '{}']]
        }
    }

    def 'a binding with a non-BMP character and a quote is written as its canonical text'() {
        given:
        def harness = openIn(harnesses)

        when:
        def preparation = harness.prepare(turn: [new NamedValue('entry', new JsonString('🪁 "é"'))])
        def wire = body(preparation)

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            wire.input?.last()?.content == [[type: 'input_text', text: '{"name":"entry","value":"🪁 \\"é\\""}']]
        }
    }

    def 'only the present #present blocks occupy the registered request order'() {
        given:
        def harness = openIn(harnesses)
        def run = new RunInstructions(ResponsesFixtures.bytes(RUN_TEXT))

        when:
        def preparation = harness.prepare(context + [runInstructions: run])
        def wire = body(preparation)

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            wire.input*.role == roles
            wire.input?.collect { it.content.first().text } == [INSTRUCTION_TEXT] + content
        }

        where:
        present                    | context                                                         || roles                                              | content
        'version context'          | [versionContext: [BINDING]]                                     || ['developer', 'user', 'developer']                 | [BINDING_TEXT, RUN_TEXT]
        'shared'                   | [shared: [BINDING]]                                             || ['developer', 'developer', 'user']                 | [RUN_TEXT, BINDING_TEXT]
        'turn'                     | [turn: [BINDING]]                                               || ['developer', 'developer', 'user']                 | [RUN_TEXT, BINDING_TEXT]
        'version, shared and turn' | [versionContext: [BINDING], shared: [BINDING], turn: [BINDING]] || ['developer', 'user', 'developer', 'user', 'user'] | [BINDING_TEXT, RUN_TEXT, BINDING_TEXT, BINDING_TEXT]
    }

    def 'a plain text answer carries no JSON output format and no extra developer message'() {
        given:
        def harness = openIn(harnesses)

        when:
        def preparation = harness.prepare(format: new AnswerFormat.Text())
        def wire = body(preparation)

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            wire.text?.format == [type: 'text']
            wire.input*.role == ['developer', 'user']
        }
    }

    def 'the #label answer format writes its own output format member'() {
        given:
        def harness = openIn(harnesses)

        when:
        def preparation = harness.prepare(format: format)
        def wire = body(preparation)

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            wire.text?.format?.type == type
            wire.text?.format?.subMap(['strict']) == strictMember
            wire.text?.format?.containsKey('schema') == carriesSchema
            wire.text?.format?.schema?.properties == schemaProperties
            wire.text?.format?.schema?.required == schemaRequired
            wire.input*.role == roles
        }

        where:
        label                 | format                                                                  || type          | strictMember    | carriesSchema | schemaProperties  | schemaRequired  | roles
        'JSON text'           | new AnswerFormat.JsonText(tool().inputSchema())                         || 'text'        | [:]             | false         | null              | null            | ['developer', 'developer', 'user']
        'JSON object'         | new AnswerFormat.JsonObject()                                           || 'json_object' | [:]             | false         | null              | null            | ['developer', 'user']
        'relaxed JSON schema' | new AnswerFormat.JsonSchema(tool().inputSchema(), Strictness.RELAXED)  || 'json_schema' | [strict: false] | true          | SCHEMA_PROPERTIES | SCHEMA_REQUIRED | ['developer', 'user']
        'strict JSON schema'  | new AnswerFormat.JsonSchema(tool().inputSchema(), Strictness.STRICT)   || 'json_schema' | [strict: true]  | true          | SCHEMA_PROPERTIES | SCHEMA_REQUIRED | ['developer', 'user']
    }

    def 'function offers write #label'() {
        given:
        def harness = openIn(harnesses)

        when:
        def preparation = harness.prepare(offer: offer)
        def wire = body(preparation)

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            wire.containsKey('tools') == hasTools
            (wire.tools ?: [])*.subMap(['type', 'name', 'strict', 'description']) == functions
            (wire.tools ?: [])*.parameters*.properties == parameterProperties
            wire.subMap(['parallel_tool_calls']) == parallelMember
            !wire.containsKey('tool_choice')
        }

        where:
        label                                 | offer                                                                                     || hasTools | functions                                                                                           | parameterProperties     | parallelMember
        'no function members for answer-only' | new ToolOffer.AnswerOnly()                                                                || false    | []                                                                                                  | []                      | [:]
        'a single selection'                  | new ToolOffer.Offered([tool()], ToolSelectionMode.SINGLE)                                 || true     | [[type: 'function', name: 'lookup', strict: true, description: LOOKUP_DESCRIPTION]]                 | [SCHEMA_PROPERTIES]     | [parallel_tool_calls: false]
        'a parallel selection'                | new ToolOffer.Offered([tool()], ToolSelectionMode.PARALLEL)                               || true     | [[type: 'function', name: 'lookup', strict: true, description: LOOKUP_DESCRIPTION]]                 | [SCHEMA_PROPERTIES]     | [parallel_tool_calls: true]
        'a relaxed function'                  | new ToolOffer.Offered([tool(strictness: Strictness.RELAXED)], ToolSelectionMode.PARALLEL) || true     | [[type: 'function', name: 'lookup', strict: false, description: LOOKUP_DESCRIPTION]]                | [SCHEMA_PROPERTIES]     | [parallel_tool_calls: true]
    }

    def 'function strictness is independent of the strictness of the answer schema'() {
        given:
        def function = tool(strictness: Strictness.RELAXED)
        def harness = openIn(harnesses)

        when:
        def preparation = harness.prepare(offer: new ToolOffer.Offered([function], ToolSelectionMode.SINGLE),
            format: new AnswerFormat.JsonSchema(function.inputSchema(), Strictness.STRICT))
        def wire = body(preparation)

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            wire.text?.format?.strict == true
            wire.tools*.strict == [false]
        }
    }

    def 'a function name is converted to the provider alphabet and the offered order leaves the frozen body unchanged'() {
        given:
        def harness = openIn(harnesses)
        def dotted = tool(name: 'alpha.beta')
        def plain = tool(name: 'omega')

        when:
        def original = harness.prepare(offer: new ToolOffer.Offered([plain, dotted], ToolSelectionMode.PARALLEL))
        def reordered = harness.prepare(offer: new ToolOffer.Offered([dotted, plain], ToolSelectionMode.PARALLEL))

        then:
        verifyAll {
            original instanceof Preparation.Prepared
            reordered instanceof Preparation.Prepared
            body(original).tools*.name == ['alpha_beta', 'omega']
            frozen(original)?.body() == frozen(reordered)?.body()
        }
    }

    def 'qualified inline media travels as its exact data URL in the registered request position'() {
        given:
        def harness = openIn(harnesses, mediaKinds: [MediaKind.PNG, MediaKind.PDF, MediaKind.JPEG])

        when:
        def preparation = harness.prepare(versionContext: [BINDING], shared: [BINDING],
            media: [MediaSamples.media('image/png', MediaSamples.PNG_HEADER),
                    MediaSamples.media('application/pdf', MediaSamples.PDF_HEADER),
                    MediaSamples.media('image/jpeg', MediaSamples.JPEG_HEADER)])
        def wire = body(preparation)

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            wire.input*.role == ['developer', 'user', 'user', 'user', 'user', 'user']
            wire.input*.content*.first()*.subMap(['type', 'image_url', 'file_data']) == [
                [type: 'input_text'],
                [type: 'input_text'],
                [type: 'input_image', image_url: 'data:image/png;base64,' + MediaSamples.PNG_BASE64],
                [type: 'input_file', file_data: 'data:application/pdf;base64,' + MediaSamples.PDF_BASE64],
                [type: 'input_image', image_url: 'data:image/jpeg;base64,' + MediaSamples.JPEG_BASE64],
                [type: 'input_text']]
            !wire.input.any { item -> item.content.any { part -> part.containsKey('file_id') || part.image_url?.startsWith('http') } }
        }
    }

    def 'the optimization key is written only for a reuse call that has a route key and follows the partition, beside an independent store choice #store'() {
        given:
        def keyed = openIn(harnesses, digest: true)
        def unkeyed = openIn(harnesses)

        when:
        def alpha = keyed.prepare(store: store, partition: 'alpha')
        def alphaAgain = keyed.prepare(store: store, partition: 'alpha')
        def beta = keyed.prepare(store: store, partition: 'beta')
        def withoutKey = unkeyed.prepare(store: store)

        then:
        verifyAll {
            alpha instanceof Preparation.Prepared
            beta instanceof Preparation.Prepared
            withoutKey instanceof Preparation.Prepared
            body(alpha).prompt_cache_key instanceof String
            body(alpha).prompt_cache_key == body(alphaAgain).prompt_cache_key
            body(alpha).prompt_cache_key != body(beta).prompt_cache_key
            !body(withoutKey).containsKey('prompt_cache_key')
            !body(alpha).containsKey('prompt_cache_options')
            body(alpha).subMap(['store']) == storeMember
            body(withoutKey).subMap(['store']) == storeMember
        }

        where:
        store | storeMember
        null  | [:]
        true  | [store: true]
        false | [store: false]
    }

    def 'a request at its exact encoded size freezes through the #bound bound and one byte less freezes nothing'() {
        given:
        def reference = openIn(harnesses).prepare()
        def size = frozen(reference)?.body()?.size() ?: UNMEASURED_BOUND
        def exact = openIn([(bound): size], harnesses)
        def oneByteShort = openIn([(bound): size - ONE_BYTE], harnesses)

        when:
        def atLimit = exact.prepare()
        def overLimit = oneByteShort.prepare()

        then:
        verifyAll {
            reference instanceof Preparation.Prepared
            atLimit instanceof Preparation.Prepared
            frozen(atLimit)?.body()?.size() == size
            overLimit == new Preparation.Refused(PreparationProblem.REQUEST_TOO_LARGE)
            frozen(overLimit) == null
            oneByteShort.peer.requests().empty
        }

        where:
        bound << ['transportBytes', 'frozenRequestBytes']
    }

    def 'the request bound counts the escaped bytes of the frozen body, not the characters of the value'() {
        given:
        def reference = openIn(harnesses)
        def plain = reference.prepare(turn: [new NamedValue('entry', new JsonString('x' * REPEATED_CHARACTERS))])
        def quoted = reference.prepare(turn: [new NamedValue('entry', new JsonString('"' * REPEATED_CHARACTERS))])
        def quotedSize = frozen(quoted)?.body()?.size() ?: UNMEASURED_BOUND
        def bounded = openIn(harnesses, transportBytes: quotedSize - ONE_BYTE)

        when:
        def underBound = bounded.prepare(turn: [new NamedValue('entry', new JsonString('x' * REPEATED_CHARACTERS))])
        def overBound = bounded.prepare(turn: [new NamedValue('entry', new JsonString('"' * REPEATED_CHARACTERS))])

        then:
        verifyAll {
            plain instanceof Preparation.Prepared
            quoted instanceof Preparation.Prepared
            frozen(plain)?.body()?.size() < quotedSize
            underBound instanceof Preparation.Prepared
            overBound == new Preparation.Refused(PreparationProblem.REQUEST_TOO_LARGE)
            frozen(overBound) == null
        }
    }
}
