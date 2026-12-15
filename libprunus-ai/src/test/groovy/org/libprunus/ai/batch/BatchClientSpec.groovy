package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.catalog.fixture.CatalogTestData.identity
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.text
import static org.libprunus.ai.request.fixture.RequestTestData.mediaBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.offeredTools
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.identity.BatchStageId
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.reasoning.ReasoningEffort
import org.libprunus.ai.request.*
import org.libprunus.ai.routing.CachePartition
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.json.JsonString
import spock.lang.Specification

class BatchClientSpec extends Specification {
    def "preparing a valid ordered file batch freezes its original members"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def first = fixture.member(FIRST, [notAfter: NOW.plusSeconds(4)])
        def second = fixture.member(SECOND, [notAfter: NOW.plusSeconds(2)])
        def callerList = [first, second]
        def request = fixture.preparation(callerList)
        callerList.reverse(true)
        callerList.clear()

        when:
        def result = client.prepare(request)

        then:
        result instanceof BatchPreparing.Prepared
        result.stage() instanceof FrozenBatchStage.Upload
        def fields = result.stage().fields()
        assert fixture.protocol.boundaries.size() == 1
        def boundary = fixture.protocol.boundaries.first()
        verifyAll {
            fields.original().stage() == request.stage()
            fields.manifest().id() == request.id()
            fields.manifest().members()*.id() == [first.id(), second.id()]
            fields.manifest().members()*.ordinal() == [0, 1]
            fields.notAfter() == Optional.of(NOW.plusSeconds(2))
            fields.original().manifestDigest() == fields.manifest().digest()
            text(fields.request().body()) == '--' + boundary + '\r\n' +
                'Content-Disposition: form-data; name="file"; filename="batch.jsonl"\r\n' +
                'Content-Type: application/jsonl\r\n\r\n' + FIRST_LINE + '\n' + SECOND_LINE + '\n' +
                '\r\n--' + boundary + '--\r\n'
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "preparing a populated member encodes every projected block and generation setting in the upload"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def generation = [
            instruction: new VersionedText(new InstructionVersion('fixture/instruction/projection/1'), 'Describe the "kite".'),
            versionContext: [new NamedValue('version', new JsonString('paper'))],
            media: [mediaBuilder().build()],
            runInstructions: new RunInstructions(utf8('Keep the "shape".')),
            shared: [new NamedValue('shared', new JsonString('diamond'))],
            turn: [new NamedValue('turn', new JsonString('blue'))],
            format: new AnswerFormat.JsonObject(),
            reasoning: new ReasoningRequest(Optional.of(ReasoningEffort.LOW), SummarySelection.REQUEST),
            maximumOutputTokens: 37
        ]
        def request = fixture.preparation([fixture.member(FIRST, [generation: generation])])
        def line = '{"custom_id":"north","input":"Describe the \\"kite\\".","context":[' +
            '{"kind":"VERSION_CONTEXT","value":{"name":"version","value":"paper"}},' +
            '{"kind":"MEDIA","mime":"image/png","hex":"0102"},' +
            '{"kind":"RUN_INSTRUCTIONS","value":"Keep the \\"shape\\"."},' +
            '{"kind":"SHARED","value":{"name":"shared","value":"diamond"}},' +
            '{"kind":"TURN","value":{"name":"turn","value":"blue"}}],' +
            '"format":"JsonObject","effort":"low","summary":"REQUEST","maximum_output_tokens":37}'

        when:
        def result = client.prepare(request)

        then:
        result instanceof BatchPreparing.Prepared
        result.stage() instanceof FrozenBatchStage.Upload
        fixture.protocol.boundaries.size() == 1
        def boundary = fixture.protocol.boundaries.first()
        verifyAll {
            text(result.stage().fields().request().body()) == '--' + boundary + '\r\n' +
                'Content-Disposition: form-data; name="file"; filename="batch.jsonl"\r\n' +
                'Content-Type: application/jsonl\r\n\r\n' + line + '\n\r\n--' + boundary + '--\r\n'
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "adding one prohibited member feature refuses file preparation for #feature"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def valid = fixture.preparation()
        def changed = fixture.preparation([fixture.member(FIRST), fixture.member(SECOND, mutation)])

        when:
        def prepared = client.prepare(valid)
        def refused = client.prepare(changed)

        then:
        verifyAll {
            prepared instanceof BatchPreparing.Prepared
            refused == new BatchPreparing.Refused(problem)
            fixture.peer.requests().empty
            fixture.authority.consumeCalls.get() == 0
        }

        cleanup:
        fixture?.close()

        where:
        feature         | mutation                                                                                           || problem
        'function tool' | [generation: [tools: offeredTools()]]                                                               || BatchPreparationProblem.MEMBER_INVALID
        'search'        | [generation: [search: new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All())]]       || BatchPreparationProblem.MEMBER_INVALID
        'streaming'     | [delivery: Delivery.STREAM]                                                                         || BatchPreparationProblem.CAPABILITY_UNSUPPORTED
        'different pin' | [model: identity('kite', 'different-descriptor')]                                                    || BatchPreparationProblem.BINDING_MISMATCH
    }

    def "preparation accepts an absent member partition and refuses a populated partition common to every member"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def request = fixture.preparation([fixture.member(FIRST, memberOptions), fixture.member(SECOND, memberOptions)])

        when:
        def result = client.prepare(request)

        then:
        verifyAll {
            if (memberOptions.isEmpty()) {
                assert result instanceof BatchPreparing.Prepared
                assert result.stage() instanceof FrozenBatchStage.Upload
                assert result.stage().fields().manifest().members().size() == request.members().size()
            } else {
                assert result == new BatchPreparing.Refused(BatchPreparationProblem.CAPABILITY_UNSUPPORTED)
                assert fixture.protocol.memberBudgets.empty
                assert fixture.protocol.boundaries.empty
            }
            fixture.authority.consumeCalls.get() == 0
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        memberOptions << [[:], [partition: CachePartition.of(utf8('partition-kite'))]]
    }

    def "repeating only a member ID refuses preparation"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def valid = fixture.preparation()
        def duplicate = new BatchInput(valid.members()[0].id(), valid.members()[1].request())

        when:
        def result = client.prepare(fixture.preparation([valid.members()[0], duplicate]))

        then:
        verifyAll {
            result == new BatchPreparing.Refused(BatchPreparationProblem.DUPLICATE_MEMBER)
            valid.members()*.id()*.text() == [FIRST, SECOND]
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "the pinned eight-member preparation limit refuses the ninth member"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def members = (1..9).collect { fixture.member('member-' + it) }

        when:
        def atLimit = client.prepare(fixture.preparation(members.take(8)))
        def beyond = client.prepare(fixture.preparation(members))

        then:
        verifyAll {
            atLimit instanceof BatchPreparing.Prepared
            atLimit.stage().fields().manifest().members()*.id() == members.take(8)*.id()
            beyond == new BatchPreparing.Refused(BatchPreparationProblem.LIMIT_EXCEEDED)
            fixture.protocol.memberBudgets.size() == 8
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "file batch operations require a codec at registration"() {
        given:
        def fixture = new BatchTestData()
        def supported = fixture.open().batch()
        def request = fixture.preparation()
        assert supported.prepare(request) instanceof BatchPreparing.Prepared

        when:
        fixture.open(false)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Batch protocol is required'
            fixture.authority.consumeCalls.get() == 0
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "only the original file and exact asserted deadline can freeze creation for #scenario"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def file = fixture.file('17', Optional.ofNullable(original))
        def stage = new FileCreationStage(new BatchStageId('create-17'), Optional.ofNullable(assertion))

        when:
        def result = client.prepareCreation(client.fileCreation(file, stage))

        then:
        verifyAll {
            if (matches) {
                assert result instanceof BatchPreparing.Prepared
                assert result.stage() instanceof FrozenBatchStage.FileCreation
                assert result.stage().file().is(file)
                assert result.stage().fields().notAfter() == Optional.ofNullable(original)
                assert result.stage().fields().manifest().digest() == file.upload().manifestDigest()
                assert text(result.stage().fields().request().body()) == '{"file":"file-17"}'
            } else {
                assert result == new BatchPreparing.Refused(BatchPreparationProblem.BINDING_MISMATCH)
            }
            file.cleanupTarget().locator() == new ObjectLocator.Versioned(new ObjectVersion(VERSION))
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        scenario         | original           | assertion          || matches
        'equal'          | NOW.plusSeconds(2) | NOW.plusSeconds(2) || true
        'both absent'    | null               | null               || true
        'omitted'        | NOW.plusSeconds(2) | null               || false
        'unexpected'     | null               | NOW.plusSeconds(2) || false
        'earlier'        | NOW.plusSeconds(2) | NOW.plusSeconds(1) || false
        'later'          | NOW.plusSeconds(2) | NOW.plusSeconds(3) || false
    }
}
