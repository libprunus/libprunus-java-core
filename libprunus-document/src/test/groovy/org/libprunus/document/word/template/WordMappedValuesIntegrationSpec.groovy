package org.libprunus.document.word.template

import org.libprunus.document.rendering.RenderIntent
import org.libprunus.document.rendering.ScalarKind
import org.libprunus.document.template.TemplateContract.TemplateSyntax
import org.libprunus.document.template.mapping.MappingLimits
import org.libprunus.document.template.mapping.PositionFact
import org.libprunus.document.template.mapping.PositionIntent
import org.libprunus.document.template.mapping.ValueTree
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.value.WordValueRefusal
import org.libprunus.json.JsonBoolean
import org.libprunus.json.JsonMember
import org.libprunus.json.JsonNull
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonString
import spock.lang.Specification

class WordMappedValuesIntegrationSpec extends Specification {
    private static final ValuePosition VALUE = ValuePosition.ROOT.member('label')
    private static final String TEXT = 'Sample ledger'
    private static final PositionFact.Scalar FACT = new PositionFact.Scalar(VALUE, ScalarKind.ONE_LINE_TEXT, Optional.empty())
    private enum Input { VALID, TOO_COMPLEX, DUPLICATE, WRONG_KIND, NULL, INVALID_INTENT, VALUE_TOO_LONG, NO_FACT }

    def 'mapped Word values write the checked field or refuse it at its exact position without output'() {
        given:
        def original = new JsonMember('label', new JsonString(TEXT))
        def members = switch (input) {
            case Input.VALID, Input.TOO_COMPLEX, Input.VALUE_TOO_LONG, Input.NO_FACT -> [original]
            case Input.DUPLICATE -> [original, original]
            case Input.WRONG_KIND -> [new JsonMember('label', new JsonObject([]))]
            case Input.NULL -> [new JsonMember('label', JsonNull.NULL)]
            case Input.INVALID_INTENT -> [new JsonMember('label', JsonBoolean.TRUE)]
        }
        def tree = ValueTree.builder(new JsonObject(members))
        if (input == Input.INVALID_INTENT) {
            tree.facts([new PositionFact.Scalar(VALUE, ScalarKind.BOOLEAN, Optional.empty())])
                .intents([new PositionIntent(VALUE, RenderIntent.MARKDOWN)])
        } else if (input in [Input.VALID, Input.TOO_COMPLEX, Input.DUPLICATE, Input.VALUE_TOO_LONG]) {
            tree.facts([FACT])
        }
        if (input == Input.TOO_COMPLEX) tree.limits(MappingLimits.builder().maximumDepth(0).build())
        if (input == Input.VALUE_TOO_LONG) tree.limits(MappingLimits.builder().maximumSingleValueCharacters(TEXT.length() - 1).build())
        def bytes = WordTemplateBuilder.template().paragraph('Opening').paragraph('{{label}}').build()
        def template = new WordTemplate(new ByteArrayInputStream(bytes), TemplateSyntax.SCALAR_LIST)
        def request = WordRequest.builder().template(template).tree(tree.build()).limits(WordLimitsBuilder.limits()).build()
        def output = new ByteArrayOutputStream()

        when:
        def result = WordTemplates.fill(request, output)

        then:
        verifyAll {
            if (refusal == null) {
                assert result instanceof WordFill.Filled
                assert WordReadback.of(output.toByteArray()).bodyTexts() == ['Opening', TEXT]
            } else {
                assert result == WordFill.Unfilled.at(refusal, VALUE)
                assert output.size() == 0
            }
        }

        where:
        input                || refusal
        Input.VALID          || null
        Input.TOO_COMPLEX    || WordValueRefusal.STRUCTURAL_LIMIT
        Input.DUPLICATE      || WordValueRefusal.DUPLICATE_MEMBER
        Input.WRONG_KIND     || WordValueRefusal.WRONG_KIND
        Input.NULL           || WordValueRefusal.NULL_VALUE
        Input.INVALID_INTENT || WordValueRefusal.INVALID_INTENT
        Input.VALUE_TOO_LONG || WordValueRefusal.VALUE_TOO_LONG
        Input.NO_FACT        || WordValueRefusal.INVALID_POSITION_FACT
    }
}
