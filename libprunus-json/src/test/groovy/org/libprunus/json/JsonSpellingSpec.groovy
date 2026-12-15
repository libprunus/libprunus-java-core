package org.libprunus.json

import spock.lang.Specification

class JsonSpellingSpec extends Specification {

    def "forToken gives the fixed spelling #text of the structural and literal token #token with its width"() {
        when:
        def spelling = JsonSpelling.forToken(token)

        then:
        verifyAll {
            spelling.text() == text
            spelling.width() == text.length()
        }

        where:
        token                  || text
        JsonToken.START_OBJECT || '{'
        JsonToken.END_OBJECT   || '}'
        JsonToken.START_ARRAY  || '['
        JsonToken.END_ARRAY    || ']'
        JsonToken.TRUE         || 'true'
        JsonToken.FALSE        || 'false'
        JsonToken.NULL         || 'null'
    }

    def "forToken refuses the payload token #token because its spelling is not fixed"() {
        when:
        JsonSpelling.forToken(token)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'token has a payload'

        where:
        token << [JsonToken.MEMBER_NAME, JsonToken.STRING, JsonToken.NUMBER]
    }

    def "the punctuation spellings are the quote, comma and colon, and the absent separator is empty with width zero"() {
        expect:
        verifyAll {
            JsonSpelling.QUOTE.text() == '"'
            JsonSpelling.COMMA.text() == ','
            JsonSpelling.COLON.text() == ':'
            JsonSpelling.NO_SEPARATOR.text() == ''
            JsonSpelling.NO_SEPARATOR.width() == 0
        }
    }
}
