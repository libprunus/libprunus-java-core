package org.libprunus.ai.cache

import static org.libprunus.ai.cache.fixture.CacheTestData.toolBlock
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.request.NamedValue
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonArray
import org.libprunus.json.JsonBoolean
import org.libprunus.json.JsonMember
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonString
import spock.lang.Specification

class CacheBlockBytesSpec extends Specification {
    private static final String BINDING = '{"name":"catalog","value":"é🪁"}'
    private static final String TOOL = '{"description":"é🪁","name":"actual_name","schema":{},"strict":true}'
    private static final String HINTS = '{"openWorldHint":false,"readOnlyHint":true}'

    def "encodes a multibyte binding at its exact byte budget"() {
        given:
        def value = new NamedValue('catalog', new JsonString('é🪁'))
        def expected = utf8(BINDING)

        expect:
        CacheBlockBytes.binding(value, expected.size()) == expected
    }

    def "refuses one byte below the multibyte binding budget"() {
        given:
        def value = new NamedValue('catalog', new JsonString('é🪁'))
        def log = new RefusalLogCapture()

        when:
        CacheBlockBytes.binding(value, utf8(BINDING).size() - 1)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Canonical cache JSON exceeds the byte budget'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'cache binding')

        cleanup:
        log?.close()
    }

    def "refuses a binding whose budget is #scenario"(String scenario, int budget, RefusalRule rule, String message) {
        given:
        def value = new NamedValue('catalog', new JsonString('kite'))
        def log = new RefusalLogCapture()

        when:
        CacheBlockBytes.binding(value, budget)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(rule.label(), 'cache binding')

        cleanup:
        log?.close()

        where:
        scenario         | budget                 || rule                       | message
        'zero'           | 0                      || RefusalRule.POSITIVE       | 'Cache binding must be positive'
        'above capacity' | Bytes.MAXIMUM_SIZE + 1 || RefusalRule.LIMIT_EXCEEDED | 'Cache JSON budget exceeds byte capacity'
    }

    def "refuses a binding tree that exhausts its node budget #scenario"(String scenario, int budget) {
        given:
        def content = new JsonArray([new JsonArray([JsonBoolean.TRUE]), JsonBoolean.FALSE])
        def value = new NamedValue('catalog', content)
        def log = new RefusalLogCapture()

        when:
        CacheBlockBytes.binding(value, budget)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Cache JSON tree exceeds the byte budget'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'cache binding')

        cleanup:
        log?.close()

        where:
        scenario                  | budget
        'at the first container' | 2
        'after a nested child'   | 5
    }

    def "encodes the tool definition and its hints at the exact UTF-8 budget"() {
        given:
        def expected = utf8(TOOL + HINTS)

        expect:
        CacheBlockBytes.tool(tool(), expected.size()) == expected
    }

    def "encodes the declared strictness in the canonical tool definition"() {
        given:
        def projected = CacheBlockBytes.ToolBlock.builder(org.libprunus.ai.construction.ConstructionBounds.PROFILE)
            .name('actual_name').description('é🪁').inputSchema(new JsonObject([])).strictness(strictness).hints(new JsonObject([])).build()

        when:
        def bytes = CacheBlockBytes.tool(projected, 200)

        then:
        bytes == utf8(expected)

        where:
        strictness                               || expected
        org.libprunus.ai.schema.Strictness.STRICT  || TOOL
        org.libprunus.ai.schema.Strictness.RELAXED || '{"description":"é🪁","name":"actual_name","schema":{},"strict":false}'
    }

    def "orders escaped and supplementary object member names by canonical UTF-16 order"() {
        given:
        def content = new JsonObject([
            new JsonMember('🪁', JsonBoolean.TRUE),
            new JsonMember('z', JsonBoolean.FALSE),
            new JsonMember('"', JsonBoolean.TRUE),
            new JsonMember('é', JsonBoolean.FALSE)
        ])
        def binding = new NamedValue('probe', content)
        def expected = utf8('{"name":"probe","value":{"\\"":true,"z":false,"é":false,"🪁":true}}')

        when:
        def bytes = CacheBlockBytes.binding(binding, expected.size())

        then:
        bytes == expected
    }

    def "projected names keep their tool grammar under #alphabet registered keys"() {
        given:
        def bounds = org.libprunus.ai.construction.ConstructionBounds.builder()
            .identifierAlphabet(alphabet).build()
        def builder = CacheBlockBytes.ToolBlock.builder(bounds).name('read_kite-2').description('Lookup')
            .inputSchema(new JsonObject([])).strictness(org.libprunus.ai.schema.Strictness.RELAXED).hints(new JsonObject([]))
        def log = new RefusalLogCapture()

        when:
        builder.name('Café')

        then:
        thrown(IllegalArgumentException)
        log.assertRefusal(RefusalRule.INVALID_SYNTAX.label(), 'provider tool name')
        builder.build().name() == 'read_kite-2'

        cleanup:
        log?.close()

        where:
        alphabet << org.libprunus.ai.construction.ConstructionBounds.IdentifierAlphabet.values()
    }

    def "the tool builder reports missing #subject from its build entry"() {
        given:
        def builder = CacheBlockBytes.ToolBlock.builder(org.libprunus.ai.construction.ConstructionBounds.PROFILE)
        supplied.each { field, value -> builder."${field}"(value) }
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        supplied                                                                            || subject             | message
        [:]                                                                                 || 'provider tool name' | 'Provider tool name is required'
        [name: 'kite']                                                                        || 'tool description'  | 'Tool description is required'
        [name: 'kite', description: 'Lookup']                                                 || 'tool input schema' | 'Tool input schema is required'
        [name: 'kite', description: 'Lookup', inputSchema: new JsonObject([])]                  || 'tool strictness'   | 'Tool strictness is required'
        [name: 'kite', description: 'Lookup', inputSchema: new JsonObject([]), strictness: org.libprunus.ai.schema.Strictness.STRICT] || 'provider tool hints' | 'Provider tool hints are required'
    }

    def "refuses a tool when its remaining hint budget is #scenario"(String scenario, int budget, String message) {
        given:
        def projected = tool()
        def log = new RefusalLogCapture()

        when:
        CacheBlockBytes.tool(projected, budget)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'cache tool block')

        cleanup:
        log?.close()

        where:
        scenario            | budget                       || message
        'one byte short'    | utf8(TOOL + HINTS).size() - 1 || 'Canonical cache JSON exceeds the byte budget'
        'completely spent' | utf8(TOOL).size()             || 'Cache tool block exceeds the byte limit'
    }

    private static CacheBlockBytes.ToolBlock tool() {
        toolBlock('é🪁', new JsonObject([
            new JsonMember('readOnlyHint', JsonBoolean.TRUE), new JsonMember('openWorldHint', JsonBoolean.FALSE)
        ]))
    }
}
