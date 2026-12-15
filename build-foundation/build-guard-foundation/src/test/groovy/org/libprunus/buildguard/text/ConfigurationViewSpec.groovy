package org.libprunus.buildguard.text

import spock.lang.Specification
import tools.jackson.core.JsonToken

class ConfigurationViewSpec extends Specification {

    def "A nested document yields one entry per token with its pointer, value and offset"() {
        when:
        def view = ConfigurationView.parse('{"a":[1,"x"],"b":true}')

        then:
        verifyAll {
            view.entries()*.kind() == [JsonToken.START_OBJECT, JsonToken.PROPERTY_NAME, JsonToken.START_ARRAY,
                JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_STRING, JsonToken.END_ARRAY, JsonToken.PROPERTY_NAME,
                JsonToken.VALUE_TRUE, JsonToken.END_OBJECT]
            view.entries()[0].pointer() == ''
            view.entries()[3].pointer() == '/a/0'
            view.entries()[4].pointer() == '/a/1'
            view.entries()[7].pointer() == '/b'
            view.entries()*.offset() == [0, 1, 5, 6, 8, 11, 13, 17, 21]
            view.entries()[1].value() == 'a'
            view.entries()[3].value() == '1'
            view.entries()[4].value() == 'x'
        }
    }

    def "A document that is a single scalar has one root entry"() {
        when:
        def view = ConfigurationView.parse('"alone"')

        then:
        view.entries().size() == 1
        view.entries().first().kind() == JsonToken.VALUE_STRING
        view.entries().first().value() == 'alone'
        view.entries().first().pointer() == ''
    }

    def "A document with a second root value is refused"() {
        when:
        ConfigurationView.parse(text)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Multiple configuration roots'

        where:
        text << ['{} {}', '1 2', '[] "x"']
    }

    def "A blank document is refused as empty"() {
        when:
        ConfigurationView.parse(text)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Empty configuration'

        where:
        text << ['', '   ']
    }

    def "The entries of a view cannot be modified"() {
        given:
        def view = ConfigurationView.parse('[]')

        when:
        view.entries().clear()

        then:
        thrown(UnsupportedOperationException)
        view.entries().size() == 2
    }
}
