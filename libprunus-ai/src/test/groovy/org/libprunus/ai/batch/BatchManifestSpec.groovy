package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.identity.CustomId
import org.libprunus.ai.request.AnswerFormat
import spock.lang.Specification

class BatchManifestSpec extends Specification {
    def "the frozen index keeps original member positions and returns no member for an unknown ID"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def input = fixture.preparation([fixture.member(SECOND), fixture.member(FIRST)])

        when:
        def prepared = client.prepare(input)
        def manifest = prepared.stage().fields().manifest()

        then:
        verifyAll {
            manifest.id() == input.id()
            manifest.members() == [new BatchMember(new CustomId(SECOND), 0), new BatchMember(new CustomId(FIRST), 1)]
            manifest.member(new CustomId(FIRST)) == Optional.of(new BatchMember(new CustomId(FIRST), 1))
            manifest.member(new CustomId('unknown')).isEmpty()
        }

        when:
        manifest.members().clear()

        then:
        thrown(UnsupportedOperationException)
        manifest.members()*.id() == input.members()*.id()

        cleanup:
        fixture?.close()
    }

    def "the checked lookup forms the original member decoding on demand as a fresh value per lookup"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def format = new AnswerFormat.JsonText(new org.libprunus.json.JsonString('kite-schema'))
        def input = fixture.preparation([
            fixture.member(FIRST, [generation: [format: format, maximumOutputTokens: 27]]), fixture.member(SECOND)])
        def prepared = client.prepare(input)
        def manifest = prepared.stage().fields().manifest()
        def member = manifest.members().first()

        when:
        def first = manifest.decoding(member).orElseThrow()
        def second = manifest.decoding(member).orElseThrow()

        then:
        verifyAll {
            first.decoding().format() == format
            first.decoding().maximumOutputTokens() == 27
            first.route() == prepared.stage().fields().original().route()
            first == second
            !first.is(second)
            manifest.decoding(manifest.members().last()).orElseThrow().decoding().format() == new AnswerFormat.Text()
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "the checked lookup refuses #changed of an original member"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def manifest = client.prepare(fixture.preparation([fixture.member(FIRST), fixture.member(SECOND)]))
            .stage().fields().manifest()

        when:
        def decoding = manifest.decoding(new BatchMember(new CustomId(id), ordinal))

        then:
        verifyAll {
            decoding.isEmpty()
            manifest.decoding(manifest.members().first()).isPresent()
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        changed              | id        | ordinal
        'the ordinal'        | FIRST     | 1
        'the identifier'     | SECOND    | 0
        'the membership'     | 'unknown' | 2
    }
}
