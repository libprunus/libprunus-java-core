package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import groovy.json.JsonSlurper
import org.libprunus.ai.catalog.MediaKind
import org.libprunus.ai.openai.responses.fixture.MediaSamples
import org.libprunus.ai.request.*
import org.libprunus.ai.schema.Strictness
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonString
import spock.lang.Specification

class CacheProjectionIntegrationSpec extends Specification {
    private static final String DESCRIPTION = 'Read the label of a sample.'
    private static final Map ARGUMENTS = [type:'object', properties:[code:[type:'string']], required:['code'], additionalProperties:false]
    private static final int SHARED_REPETITIONS = 8
    private static final int TOOL_DIGEST_BYTES = 32
    private static final String KEY_FORM = 'pc1_'
    private static final Map OTHER_ARGUMENTS = [type:'object', properties:[code:[type:'string'], extra:[type:'string']], required:['code', 'extra'], additionalProperties:false]
    private static final NamedValue SHARED = new NamedValue('catalog', new JsonString('violet tile ' * SHARED_REPETITIONS))
    private static final NamedValue FIRST_ITEM = new NamedValue('sample', new JsonString('Violet-3'))
    private static final NamedValue SECOND_ITEM = new NamedValue('sample', new JsonString('Violet-8'))

    private static FunctionTool lookup(Map changes = [:]) {
        def schema = json(ARGUMENTS)
        FunctionTool.builder().reference(new ToolReference(changes.name ?: 'lookup_label', Bytes.copyOf(new byte[TOOL_DIGEST_BYTES])))
            .description(changes.description ?: DESCRIPTION).inputSchema(schema).outputSchema(schema)
            .annotations(FunctionTool.Annotations.builder().readOnlyHint(true).openWorldHint(false).build())
            .strictness(changes.strictness ?: Strictness.STRICT).origin(FunctionTool.Origin.BUNDLED).build()
    }

    private static Map options(Map changes) {
        def tools = changes.tools ?: [lookup()]
        def options = [offer:new ToolOffer.Offered(tools, ToolSelectionMode.PARALLEL), shared:[SHARED], turn:[FIRST_ITEM],
            cacheKey:true] + changes
        options.remove('tools')
        options
    }

    private static Map emit(Map changes = [:]) {
        new JsonSlurper().parse(prepare(options(changes)).request().body().toArray()) as Map
    }

    private static Map instructionAndShared(Map body) {
        [input:body.input.take(2), tools:body.tools, key:body.prompt_cache_key]
    }

    def "the emitted request carries the instruction, shared prefix, ordered tool and a prompt cache key in the pc1 form"() {
        when:
        def body = emit()

        then:
        verifyAll {
            body.prompt_cache_key.startsWith(KEY_FORM)
            body.input*.role == ['developer', 'user', 'user']
            body.input[0].content == [[type:'input_text', text:'Use the catalog.']]
            body.input[1].content == [[type:'input_text', text:'{"name":"catalog","value":"' + 'violet tile ' * SHARED_REPETITIONS + '"}']]
            body.input[2].content == [[type:'input_text', text:'{"name":"sample","value":"Violet-3"}']]
            body.parallel_tool_calls == true
            body.tools == [[type:'function', name:'lookup_label', strict:true,
                description:DESCRIPTION + '\n{"openWorldHint":false,"readOnlyHint":true}', parameters:ARGUMENTS]]
        }
    }

    def "changing only the turn suffix leaves the prefix and tools untouched"() {
        when:
        def first = emit(turn:[FIRST_ITEM])
        def second = emit(turn:[SECOND_ITEM])

        then:
        verifyAll {
            instructionAndShared(first) == instructionAndShared(second)
            first.input.last() != second.input.last()
            second.input.last().content == [[type:'input_text', text:'{"name":"sample","value":"Violet-8"}']]
        }
    }

    def "changing only the turn content keeps the key"() {
        when:
        def first = emit(turn:[FIRST_ITEM])
        def second = emit(turn:[SECOND_ITEM])

        then:
        verifyAll {
            first.prompt_cache_key.startsWith(KEY_FORM)
            second.prompt_cache_key == first.prompt_cache_key
            first.input.last() != second.input.last()
        }
    }

    def "changing the #changed before the base boundary changes the key"() {
        when:
        def original = emit(mediaKinds:[MediaKind.PNG, MediaKind.JPEG], media:[MediaSamples.media('image/png', MediaSamples.PNG_HEADER)],
            format:new AnswerFormat.JsonSchema(json(ARGUMENTS), Strictness.STRICT))
        def altered = emit([mediaKinds:[MediaKind.PNG, MediaKind.JPEG], media:[MediaSamples.media('image/png', MediaSamples.PNG_HEADER)],
            format:new AnswerFormat.JsonSchema(json(ARGUMENTS), Strictness.STRICT)] + changes)

        then:
        verifyAll {
            original.prompt_cache_key.startsWith(KEY_FORM)
            altered.prompt_cache_key.startsWith(KEY_FORM)
            altered.prompt_cache_key != original.prompt_cache_key
        }

        where:
        changed       | changes
        'instruction' | [instruction:new VersionedText(new InstructionVersion('current'), 'Use the other catalog.')]
        'tool'        | [tools:[lookup(description:'Read another label.')]]
        'schema'      | [format:new AnswerFormat.JsonSchema(json(OTHER_ARGUMENTS), Strictness.STRICT)]
        'media item'  | [media:[MediaSamples.media('image/jpeg', MediaSamples.JPEG_HEADER)]]
    }

    def "tool order never changes the emitted tool list and its names stay sorted"() {
        when:
        def declared = emit(tools:[lookup(name:'omega_label'), lookup(name:'alpha_label')])
        def reversed = emit(tools:[lookup(name:'alpha_label'), lookup(name:'omega_label')])

        then:
        verifyAll {
            declared.tools*.name == ['alpha_label', 'omega_label']
            declared.tools == reversed.tools
        }
    }

    def "changing the tool description or strictness changes only that tool member"() {
        when:
        def original = emit().tools.first()
        def described = emit(tools:[lookup(description:'Read another label.')]).tools.first()
        def relaxed = emit(tools:[lookup(strictness:Strictness.RELAXED)]).tools.first()

        then:
        verifyAll {
            described.description == 'Read another label.\n{"openWorldHint":false,"readOnlyHint":true}'
            described - [description:described.description] == original - [description:original.description]
            relaxed.strict == false
            relaxed - [strict:false] == original - [strict:true]
        }
    }

    def "a disabled cache omits the key while every other emitted member stays the same"() {
        when:
        def enabled = emit()
        def disabled = emit(cacheKey:null)

        then:
        verifyAll {
            enabled.containsKey('prompt_cache_key')
            !disabled.containsKey('prompt_cache_key')
            !disabled.containsKey('prompt_cache_options')
            disabled == enabled - [prompt_cache_key:enabled.prompt_cache_key]
        }
    }
}
