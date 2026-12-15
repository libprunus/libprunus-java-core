package org.libprunus.ai.request

import static org.libprunus.ai.request.fixture.RequestTestData.generationBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.offeredTools
import static org.libprunus.ai.request.fixture.RequestTestData.toolBuilder

import org.libprunus.ai.request.fixture.StringSchemaReader
import org.libprunus.ai.schema.Strictness
import org.libprunus.json.JsonMember
import org.libprunus.json.JsonString
import spock.lang.Specification

class FunctionToolIntegrationSpec extends Specification {
    def "preserves input and output schemas parsed from JSON"() {
        given:
        def input = StringSchemaReader.read('{"type":"string","pattern":"^[a-z]+$"}')
        def output = StringSchemaReader.read('{"type":"boolean","title":"Accepted"}')

        when:
        def tool = toolBuilder(inputSchema: input, outputSchema: output).build()

        then:
        verifyAll {
            tool.inputSchema() == input
            tool.outputSchema() == output
            new JsonMember('pattern', new JsonString('^[a-z]+$')) in tool.inputSchema().members()
            new JsonMember('title', new JsonString('Accepted')) in tool.outputSchema().members()
            tool.inputSchema() != tool.outputSchema()
        }
    }

    def "preserves #strictness function strictness with the same strict answer format"() {
        given:
        def function = toolBuilder(strictness: strictness).build()
        def answerSchema = StringSchemaReader.read('{"type":"object","title":"Inventory"}')
        def format = new AnswerFormat.JsonSchema(answerSchema, Strictness.STRICT)

        when:
        def request = generationBuilder(format: format,
            tools: offeredTools(tools: [function])).build()

        then:
        verifyAll {
            request.format() == format
            request.format().schema() == answerSchema
            new JsonMember('title', new JsonString('Inventory')) in request.format().schema().members()
            request.format().strictness() == Strictness.STRICT
            request.tools().tools().first().strictness() == strictness
        }

        where:
        strictness << Strictness.values()
    }
}
