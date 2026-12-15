package org.libprunus.buildguard.text

import com.ibm.icu.text.MessagePattern.Part.Type
import spock.lang.Specification

class CatalogueViewSpec extends Specification {
    def 'the catalogue exposes message arguments at their original locations after JSON escapes'() {
        given:
        def prefix = '\\u6771\\n'
        String content = '{"sample":{"receipt":"' + prefix + 'Review {count, plural, one {one copy} other {# copies}}"}}'
        def configuration = ConfigurationView.parse(content)

        when:
        def view = CatalogueView.parse(content, configuration)

        then:
        def messages = view.messages()
        messages*.key() == ['/sample/receipt']
        def message = messages.first()
        verifyAll {
            message.pattern() == '東\nReview {count, plural, one {one copy} other {# copies}}'
            message.offset() == content.indexOf('"' + prefix)
            def selectors = message.parts().findAll { it.kind() == Type.ARG_SELECTOR }
            selectors*.value() == ['one', 'other']
            selectors.collect { content.substring(it.start(), it.end()) } == ['one', 'other']
            def arguments = message.parts().findAll { it.kind() == Type.ARG_NAME }
            arguments*.value() == ['count']
            arguments*.start() == [content.indexOf('count')]
        }
    }

    def 'a non-message value cannot yield a partial catalogue'() {
        given:
        def configuration = ConfigurationView.parse(content)

        when:
        CatalogueView.parse(content, configuration)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        content                                    || message
        '["Review"]'                              || 'Expected a catalogue object'
        '{"earlier":"Review","count":42}'           || 'Invalid catalogue entry /count'
    }
}
