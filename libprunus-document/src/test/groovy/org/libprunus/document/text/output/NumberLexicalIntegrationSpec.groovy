package org.libprunus.document.text.output

import org.libprunus.core.bytes.Bytes
import org.libprunus.document.rendering.ScalarKind
import org.libprunus.document.template.mapping.*
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.json.*
import spock.lang.Specification

class NumberLexicalIntegrationSpec extends Specification {
    def 'the lexeme delivered by the bounded byte reader survives mapping and final UTF-8 emission'() {
        given:
        def raw = Bytes.copyOf(literal.getBytes('UTF-8'))
        def reader = JsonReader.open(raw, new JsonLimits())
        def cursor = reader.cursor()
        assert cursor.next() && cursor.token() == JsonToken.NUMBER
        def number = new JsonNumber(cursor.text())
        assert reader.finish() instanceof JsonReadResult.Accepted
        def at = ValuePosition.ROOT.member('value')
        def tree = ValueTree.builder(new JsonObject([new JsonMember('value', number)]))
                .facts([new PositionFact.Scalar(at, ScalarKind.NUMBER, Optional.empty())]).build()
        def request = ReportText.main('{{value}}', TextOutputKind.PLAIN_TEXT).tree(tree).build()

        when:
        def result = TextTemplates.prepare(request).prepared()

        then:
        verifyAll {
            result.outputUtf8Bytes() == raw.size()
            result.fill().text().getBytes('UTF-8') == raw.toArray()
            result.consumption().uses() == [new ValueConsumption.Use(at, ValueUse.INSERTED)]
        }

        where:
        literal << ['1000', '1e3', '1000.0']
    }
}
