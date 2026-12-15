package org.libprunus.crypto

import spock.lang.Specification

class PasswordEntropySpec extends Specification {

    private static final BigInteger THRESHOLD = BigInteger.ONE.shiftLeft(128)

    def "shortestLengthWithin finds the first length that reaches the floor when the cap is #cap"() {
        given:
        def alphabet = BigInteger.valueOf(size)
        assert alphabet.pow(minimum - 1) < THRESHOLD
        assert alphabet.pow(minimum) >= THRESHOLD
        def entropy = new PasswordEntropy(alphabet)

        when:
        int length = entropy.shortestLengthWithin(cap)

        then:
        length == expectedLength

        where:
        size | minimum | cap || expectedLength
        2    | 128     | 128 || 128
        4    | 64      | 128 || 64
        16   | 32      | 128 || 32
        256  | 16      | 128 || 16
        62   | 22      | 128 || 22
        61   | 22      | 128 || 22
        10   | 39      | 40  || 39
        10   | 39      | 38  || 0
        22   | 29      | 30  || 29
        22   | 29      | 28  || 0
    }

    def "reachesAt agrees with exact arithmetic at the first reaching length and its predecessor"() {
        given:
        def alphabet = BigInteger.TEN
        boolean expected = alphabet.pow(length) >= THRESHOLD
        def entropy = new PasswordEntropy(alphabet)

        when:
        boolean reachesFloor = entropy.reachesAt(length)

        then:
        reachesFloor == expected

        where:
        length << [39, 38]
    }

    def "reachesAt accepts equality at the power-of-two floor"() {
        given:
        def alphabet = BigInteger.valueOf(16)
        int length = 32
        assert alphabet.pow(length) == THRESHOLD
        def entropy = new PasswordEntropy(alphabet)

        when:
        boolean reachesFloor = entropy.reachesAt(length)

        then:
        reachesFloor
    }
}
