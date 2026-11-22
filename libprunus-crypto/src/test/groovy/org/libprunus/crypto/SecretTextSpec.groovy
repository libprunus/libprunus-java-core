package org.libprunus.crypto

import spock.lang.Specification

class SecretTextSpec extends Specification {

    private static final String CLOSED_MESSAGE = "The secret text has been closed"
    private static final String REDACTED_TEXT = "SecretText[redacted]"
    private static final String SECRET_TEXT = "unit-test secret text"

    def "adopt takes ownership of the caller's own array so close zeroes it in place without resizing it"() {
        given:
        def characters = SECRET_TEXT.toCharArray()

        when:
        def secret = SecretText.adopt(characters)
        secret.close()

        then:
        Arrays.equals(characters, new char[SECRET_TEXT.length()])
    }

    def "reveal hands the very array to the callback, returns the callback result and leaves the secret open"() {
        given:
        def characters = SECRET_TEXT.toCharArray()
        def original = characters.clone()
        def secret = SecretText.adopt(characters)
        def received = null

        when:
        def result = secret.reveal { char[] revealed ->
            received = revealed
            "callback result"
        }

        then:
        verifyAll {
            result == "callback result"
            received.is(characters)
            Arrays.equals(characters, original)
        }
    }

    def "reveal propagates the callback's checked exception unchanged and leaves the secret open"() {
        given:
        def characters = SECRET_TEXT.toCharArray()
        def original = characters.clone()
        def secret = SecretText.adopt(characters)
        def failure = new IOException("callback failed")

        when:
        secret.reveal { throw failure }

        then:
        def propagated = thrown(IOException)
        verifyAll {
            propagated.is(failure)
            Arrays.equals(characters, original)
        }
    }

    def "reveal after close is refused and never runs the callback"() {
        given:
        def secret = SecretText.adopt(SECRET_TEXT.toCharArray())
        secret.close()
        def invoked = false

        when:
        secret.reveal { char[] revealed ->
            invoked = true
            revealed
        }

        then:
        def exception = thrown(IllegalStateException)
        verifyAll {
            exception.message == CLOSED_MESSAGE
            !invoked
        }
    }

    def "length of '#text' is #expected code points, a surrogate pair counting once"() {
        given:
        def secret = SecretText.adopt(text.toCharArray())

        when:
        def length = secret.length()

        then:
        length == expected

        where:
        text  || expected
        ""    || 0
        "abc" || 3
        "😀"   || 1
        "a😀b" || 3
        "😀😀"  || 2
    }

    def "length leaves the adopted array unchanged"() {
        given:
        def characters = SECRET_TEXT.toCharArray()
        def original = characters.clone()
        def secret = SecretText.adopt(characters)

        when:
        secret.length()

        then:
        Arrays.equals(characters, original)
    }

    def "length after close is refused"() {
        given:
        def secret = SecretText.adopt(SECRET_TEXT.toCharArray())
        secret.close()

        when:
        secret.length()

        then:
        def exception = thrown(IllegalStateException)
        exception.message == CLOSED_MESSAGE
    }

    def "closing an already closed secret throws nothing and leaves the array zeroed"() {
        given:
        def characters = SECRET_TEXT.toCharArray()
        def secret = SecretText.adopt(characters)
        secret.close()

        when:
        secret.close()

        then:
        noExceptionThrown()
        Arrays.equals(characters, new char[SECRET_TEXT.length()])
    }

    def "toString of an open secret is redacted and leaves the array unchanged"() {
        given:
        def characters = SECRET_TEXT.toCharArray()
        def original = characters.clone()
        def secret = SecretText.adopt(characters)

        when:
        def text = secret.toString()

        then:
        verifyAll {
            text == REDACTED_TEXT
            Arrays.equals(characters, original)
        }
    }

    def "toString of a closed secret is the same redacted text and does not throw"() {
        given:
        def secret = SecretText.adopt(SECRET_TEXT.toCharArray())
        secret.close()

        when:
        def text = secret.toString()

        then:
        noExceptionThrown()
        text == REDACTED_TEXT
    }

    def "secrets over equal characters are not equal and a secret is not serializable"() {
        given:
        def first = SecretText.adopt(SECRET_TEXT.toCharArray())
        def second = SecretText.adopt(SECRET_TEXT.toCharArray())

        expect:
        verifyAll {
            !first.equals(second)
            !(first instanceof Serializable)
        }
    }
}
