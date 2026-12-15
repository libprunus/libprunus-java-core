package org.libprunus.ai.client

import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.catalog.fixture.CatalogTestData
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.request.CacheIntent
import org.libprunus.ai.request.InstructionVersion
import org.libprunus.ai.request.NamedValue
import org.libprunus.ai.request.VersionedText
import org.libprunus.json.JsonString
import spock.lang.AutoCleanup
import spock.lang.Specification

class CallPreparationIntegrationSpec extends Specification {
    private enum Instruction { FOREIGN_VERSION, SHORTER_BYTES, SAME_WIDTH, LONGER_BYTES }
    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def 'the provider compiles against the bounds installed on its client'() {
        given:
        def bounds = org.libprunus.ai.construction.ConstructionBounds.builder().usageLexemeLength(17).build()

        when:
        host.client(bounds: bounds)

        then:
        host.registrations*.bounds() == [bounds]
        host.peer.requests().empty
    }

    def 'a manifest byte budget scopes the instruction manifest independently of reranking input'() {
        given:
        def bounds = org.libprunus.ai.construction.ConstructionBounds.builder().manifestUtf8Bytes(1).build()

        when:
        def ranking = new org.libprunus.ai.request.Reranking('two', ['three'], 1, bounds)

        then:
        ranking.query() == 'two'
        ranking.documents() == ['three']

        when:
        org.libprunus.ai.request.InstructionBindings.of([host.instruction], bounds)

        then:
        thrown(IllegalArgumentException)
        host.peer.requests().empty
    }

    def 'the public binding and versioned instruction expose their components as records'() {
        given:
        def value = new JsonString('paper')
        def instruction = host.instruction

        when:
        Record binding = new NamedValue('kite', value)
        Record versioned = new VersionedText(instruction.version(), instruction.text())

        then:
        binding.name() == 'kite'
        binding.value().is(value)
        versioned.version().is(instruction.version())
        versioned.text() == instruction.text()
    }

    def 'preparation freezes the complete projected UTF-8 instruction at the exact byte boundary without sending'() {
        given:
        def expected = utf8('{"prompt":"Écrire «a»."}')
        def client = host.client(maximum: expected.size())

        when:
        def preparation = client.prepare(host.request())

        then:
        verifyAll {
            preparation instanceof Preparation.Prepared
            preparation.call().request().body() == expected
            preparation.call().description().is(client.catalog().pinned(host.identity).orElseThrow())
            preparation.call().decoding().tools().isEmpty()
            host.peer.requests().empty
        }
    }

    def 'preparing an older descriptor keeps its pinned description while the current model stays selected'() {
        given:
        def older = CatalogTestData.identity(host.identity.key().text(), 'earlier')
        def client = host.client(pinnedIdentity: older)

        when:
        def result = client.prepare(host.request(model: older))

        then:
        verifyAll {
            result.call().description().is(client.catalog().pinned(older).orElseThrow())
            client.catalog().describe(older.key()).orElseThrow().registration().identity() == host.identity
            host.peer.requests().empty
        }
    }

    def 'an encoded instruction one byte over the limit produces only a size refusal and no send'() {
        given:
        def client = host.client(maximum: utf8('{"prompt":"Écrire «a»."}').size() - 1)

        when:
        def preparation = client.prepare(host.request())

        then:
        preparation == new Preparation.Refused(PreparationProblem.REQUEST_TOO_LARGE)
        host.peer.requests().empty
    }

    def 'the caller byte limit can refuse a body that fits the route'() {
        given:
        def size = utf8('{"prompt":"Écrire «a»."}').size()
        def client = host.client(frozenRequestBytes: size - 1)

        when:
        def preparation = client.prepare(host.request())

        then:
        preparation == new Preparation.Refused(PreparationProblem.REQUEST_TOO_LARGE)
        host.peer.requests().empty
    }

    def 'an instruction projection that already exceeds the caller byte limit refuses before encoding'() {
        given:
        def client = host.client(frozenRequestBytes: 2)

        when:
        def result = client.prepare(host.request())

        then:
        result == new Preparation.Refused(PreparationProblem.REQUEST_TOO_LARGE)
        host.peer.requests().empty
    }

    def 'an unregistered instruction version or different bytes cannot freeze on a fresh client'() {
        given:
        def client = host.client()
        def original = host.instruction
        def different = switch (change) {
            case Instruction.FOREIGN_VERSION -> new VersionedText(new InstructionVersion('ledger/other/1'), original.text())
            case Instruction.SHORTER_BYTES -> new VersionedText(original.version(), 'Texte.')
            case Instruction.SAME_WIDTH -> new VersionedText(original.version(), original.text().replace('a', 'b'))
            case Instruction.LONGER_BYTES -> new VersionedText(original.version(), original.text() + 'é')
        }

        when:
        def result = client.prepare(host.request(instruction: different))

        then:
        result == new Preparation.Refused(PreparationProblem.CALL_INVALID)
        host.peer.requests().empty

        where:
        change << Instruction.values()
    }

    def 'unregistered delivery or cache intent refuses before a frozen request exists'() {
        given:
        def client = host.client()

        when:
        def result = client.prepare(host.request(variation))

        then:
        result == new Preparation.Refused(problem)
        host.peer.requests().empty

        where:
        variation                     || problem
        [delivery: Delivery.STREAM]   || PreparationProblem.CAPABILITY_UNSUPPORTED
        [cache: CacheIntent.DISABLED] || PreparationProblem.RETENTION_UNAVAILABLE
    }

    def 'decoding cannot be restored when the pinned protocol has no evidence reader'() {
        given:
        def client = host.client()
        def request = host.request()
        def shape = client.prepare(request).call().decoding().shape()
        def evidence = new OriginalDecodingEvidence(new ExchangeId('original-exchange'),
            new ProtocolDecodingEvidence(utf8('unverified')))
        def restore = new DecodingRestoreRequest(request.route(), shape, new DecodingBindings([:], []), evidence)

        when:
        def result = client.restoreDecoding(restore)

        then:
        result == new DecodingRestoration.Refused(PreparationProblem.HISTORY_UNAVAILABLE)
        host.peer.requests().empty
    }
}
