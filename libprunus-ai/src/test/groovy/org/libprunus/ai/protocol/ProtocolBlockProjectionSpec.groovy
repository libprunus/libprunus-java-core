package org.libprunus.ai.protocol

import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.*
import static org.libprunus.ai.request.fixture.RequestTestData.*

import org.libprunus.ai.cache.CacheBlockBytes
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.protocol.fixture.FixtureProjection
import org.libprunus.ai.request.NamedValue
import org.libprunus.ai.schema.Strictness
import org.libprunus.ai.wire.JsonRecordReader
import org.libprunus.json.JsonString
import org.libprunus.json.JsonToken
import spock.lang.Specification

class ProtocolBlockProjectionSpec extends Specification {
    def "pins the reference projection of exact UTF-8 name and value members and reads them with the strict reader"() {
        given:
        def registration = registered()
        def value = new NamedValue('catalog', new JsonString('Café 🪁'))
        def expected = utf8('{"name":"catalog","value":"Café 🪁"}')

        when:
        def compiled = ProtocolCompiler.compile([provider()], [registration], ConstructionBounds.PROFILE).plans().first()
        def bytes = compiled.projection(SINGLE).projectBinding(value, expected.size()).bytes()
        def reader = JsonRecordReader.open(compiled.model().routes().get(SINGLE).transport().reception())
        def result = reader.read(bytes) { cursor ->
            def members = []
            while (cursor.next()) {
                def token = cursor.token()
                if (token == JsonToken.MEMBER_NAME || token == JsonToken.STRING) {
                    members.add(cursor.text())
                }
            }
            members
        }

        then:
        verifyAll {
            compiled.projection(SINGLE).projectBinding(value, expected.size() - 1) == BlockEncoding.Problem.TOO_LARGE
            bytes == expected
            result == new JsonRecordReader.Result.Accepted(['name', 'catalog', 'value', 'Café 🪁'])
        }
    }

    def "pins the reference projection of direct and description hints with explicit #strictness and omits absent hints"(Strictness strictness, boolean optional, Set<String> direct, String description, String expected) {
        given:
        def projection = new FixtureProjection(direct)
        def annotations = annotationsBuilder(true, false)
        if (optional) {
            annotations.destructiveHint(true).idempotentHint(false)
        }
        def original = toolBuilder(description: 'Inspect', annotations: annotations.build(), strictness: strictness).build()

        when:
        def projected = projection.projectTool('actual_name', original)
        def bytes = CacheBlockBytes.tool(projected, 4_096)

        then:
        verifyAll {
            projected.name() == 'actual_name'
            projected.description() == description
            projected.strictness() == strictness
            bytes == utf8(expected)
        }

        where:
        strictness | optional | direct || description | expected
        Strictness.STRICT     | true             | Set.of('readOnlyHint', 'destructiveHint')               || 'Inspect\n{"idempotentHint":false,"openWorldHint":false}'    | '{"description":"Inspect\\n{\\"idempotentHint\\":false,\\"openWorldHint\\":false}","name":"actual_name","schema":{},"strict":true}{"destructiveHint":true,"readOnlyHint":true}'
        Strictness.RELAXED    | true             | Set.of('openWorldHint', 'idempotentHint')                || 'Inspect\n{"destructiveHint":true,"readOnlyHint":true}'      | '{"description":"Inspect\\n{\\"destructiveHint\\":true,\\"readOnlyHint\\":true}","name":"actual_name","schema":{},"strict":false}{"idempotentHint":false,"openWorldHint":false}'
        Strictness.RELAXED    | false            | Set.of('readOnlyHint', 'openWorldHint')                  || 'Inspect'                                                 | '{"description":"Inspect","name":"actual_name","schema":{},"strict":false}{"openWorldHint":false,"readOnlyHint":true}'
    }
}
