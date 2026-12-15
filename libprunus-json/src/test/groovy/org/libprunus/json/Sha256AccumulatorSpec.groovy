package org.libprunus.json

import static org.libprunus.json.fixture.JsonWritingFixture.sha256
import static org.libprunus.json.fixture.JsonWritingFixture.utf8

import spock.lang.Specification

class Sha256AccumulatorSpec extends Specification {

    private static final String ABC_DIGEST = 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad'

    def "bindOutput moves an unbound accumulator to bound so that it accepts writes"() {
        given:
        def accumulator = new Sha256Accumulator()

        when:
        accumulator.bindOutput()
        accumulator.write(utf8('abc'), 3)

        then:
        HexFormat.of().formatHex(accumulator.finish().toArray()) == ABC_DIGEST
    }

    def "binding twice is refused and the first binding still digests its writes"() {
        given:
        def accumulator = new Sha256Accumulator()
        accumulator.bindOutput()
        accumulator.write(utf8('abc'), 3)

        when:
        accumulator.bindOutput()

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'SHA-256 sink is already bound to an output'
            HexFormat.of().formatHex(accumulator.finish().toArray()) == ABC_DIGEST
        }
    }

    def "binding after finish is refused"() {
        given:
        def accumulator = new Sha256Accumulator()
        accumulator.finish()

        when:
        accumulator.bindOutput()

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'SHA-256 sink is finished'
    }

    def "write before binding is refused and the finished digest is that of empty input"() {
        given:
        def accumulator = new Sha256Accumulator()

        when:
        accumulator.write(utf8('abc'), 3)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'SHA-256 sink requires an output'
            accumulator.finish().toArray() == sha256(new byte[0])
        }
    }

    def "write after finish is refused and the delivered digest stays that of the earlier input"() {
        given:
        def accumulator = new Sha256Accumulator()
        accumulator.bindOutput()
        accumulator.write(utf8('abc'), 3)
        def finished = accumulator.finish()

        when:
        accumulator.write(utf8('abc'), 3)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'SHA-256 sink is finished'
            HexFormat.of().formatHex(finished.toArray()) == ABC_DIGEST
        }
    }

    def "finishing twice is refused"() {
        given:
        def accumulator = new Sha256Accumulator()
        accumulator.finish()

        when:
        accumulator.finish()

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'SHA-256 sink is finished'
    }
}
