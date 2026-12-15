package org.libprunus.ai.request

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withManifestUtf8Bytes
import static org.libprunus.ai.request.fixture.RequestTestData.DIGEST_BYTES
import static org.libprunus.ai.request.fixture.RequestTestData.UNPAIRED_HIGH_SURROGATE
import static org.libprunus.ai.request.fixture.RequestTestData.UNPAIRED_LOW_SURROGATE
import static org.libprunus.ai.request.fixture.RequestTestData.WIRE_TEXT
import static org.libprunus.ai.request.fixture.RequestTestData.annotationsBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.toolBuilder

import org.libprunus.ai.schema.Strictness
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonMember
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonString
import spock.lang.Specification

class FunctionToolSpec extends Specification {
    def "derives the tool name from its reference and preserves typed hints for #origin"() {
        given:
        def reference = new ToolReference('list-sailcloth', Bytes.copyOf(new byte[DIGEST_BYTES]))
        def hintBuilder = annotationsBuilder(readOnly, openWorld)
        destructive.ifPresent { hintBuilder.destructiveHint(it) }
        idempotent.ifPresent { hintBuilder.idempotentHint(it) }
        def builder = toolBuilder(reference: reference, annotations: hintBuilder.build(), origin: origin)

        when:
        def tool = builder.build()

        then:
        verifyAll {
            tool.name() == reference.name()
            tool.reference() == reference
            tool.origin() == origin
            tool.annotations().readOnlyHint() == readOnly
            tool.annotations().destructiveHint() == destructive
            tool.annotations().openWorldHint() == openWorld
            tool.annotations().idempotentHint() == idempotent
        }

        where:
        origin                         | readOnly | openWorld | destructive        | idempotent
        FunctionTool.Origin.BUNDLED    | true     | false     | Optional.empty()   | Optional.empty()
        FunctionTool.Origin.DEPLOYMENT | false    | true      | Optional.of(false) | Optional.of(true)
    }

    def "preserves a tool description containing a supplementary character and line ending"() {
        given:
        def builder = toolBuilder(description: WIRE_TEXT)

        when:
        def tool = builder.build()

        then:
        tool.description() == WIRE_TEXT
    }

    def "accepts a multibyte tool description that exactly fills the caller byte limit"() {
        given:
        def description = 'éé🪁'
        def builder = toolBuilder(description: description, bounds: withManifestUtf8Bytes(8))

        when:
        def tool = builder.build()

        then:
        tool.description() == description
    }

    def "rejects a multibyte tool description one byte over the caller byte limit"() {
        given:
        def builder = toolBuilder(description: 'éé🪁', bounds: withManifestUtf8Bytes(7))

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Text exceeds the byte limit'
    }

    def "reports a missing required field before an oversized description under a caller byte limit"() {
        given:
        def builder = FunctionTool.builder(withManifestUtf8Bytes(1)).description('éé🪁')

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Reference is required'
    }

    def "rejects an unpaired surrogate in a tool description"() {
        given:
        def builder = toolBuilder(description: 'Kite ' + surrogate)

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Text contains an unpaired surrogate'

        where:
        surrogate << [UNPAIRED_HIGH_SURROGATE, UNPAIRED_LOW_SURROGATE]
    }

    def "building a function tool retains its description"() {
        given:
        def builder = toolBuilder(description: WIRE_TEXT)

        when:
        def first = builder.build()

        then:
        first.description() == WIRE_TEXT
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(toolBuilder(description: WIRE_TEXT))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    def "building tool annotations retains the idempotency hint"() {
        given:
        def builder = annotationsBuilder(false, true).idempotentHint(true)

        when:
        def first = builder.build()

        then:
        first.idempotentHint() == Optional.of(true)
    }

    def "a spent annotations builder refuses a second build"() {
        given:
        def builder = spentBuilder(annotationsBuilder(false, true).idempotentHint(true))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    def "function tool equality compares #scenario by value"() {
        given:
        def original = toolBuilder().build()
        def compared = changes?.with { row -> toolBuilder(row).build() }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        scenario | changes || equal
        'independent equivalent' | [:] || true
        'reference' | [reference: new ToolReference('read-map', Bytes.copyOf(new byte[DIGEST_BYTES]))] || false
        'description' | [description: 'Read map inventory'] || false
        'input schema' | [inputSchema: new JsonObject([new JsonMember('type', new JsonString('object'))])] || false
        'output schema' | [outputSchema: new JsonObject([new JsonMember('type', new JsonString('object'))])] || false
        'strictness' | [strictness: Strictness.RELAXED] || false
        'annotations' | [annotations: annotationsBuilder(false, false).build()] || false
        'origin' | [origin: FunctionTool.Origin.DEPLOYMENT] || false
        'null' | null || false
    }

    def "function tool annotations equality compares #scenario by value"() {
        given:
        def original = comparisonAnnotations([:])
        def compared = changes?.with { row -> comparisonAnnotations(row) }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        scenario | changes || equal
        'independent equivalent' | [:] || true
        'read-only hint' | [readOnlyHint: false] || false
        'open-world hint' | [openWorldHint: true] || false
        'destructive hint' | [destructiveHint: true] || false
        'idempotent hint' | [idempotentHint: false] || false
        'null' | null || false
    }

    private static FunctionTool.Annotations comparisonAnnotations(Map changes) {
        def builder = annotationsBuilder()
        changes.each { field, value -> builder."$field"(value) }
        builder.build()
    }
}
