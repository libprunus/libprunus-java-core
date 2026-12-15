package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.request.fixture.RequestTestData.reranking
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.BatchStageId
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.protocol.BatchProtocol
import org.libprunus.ai.protocol.BlockEncoding
import org.libprunus.ai.request.CacheIntent
import org.libprunus.ai.request.CallRequest
import org.libprunus.ai.request.RouteSelection
import org.libprunus.ai.routing.CachePartition
import spock.lang.Specification

class BatchPreparationLimitsIntegrationSpec extends Specification {
    def "preparation refuses when the available body budget drops below one complete member line"() {
        given:
        def fixture = new BatchTestData(model: modelWithUploadCap(cap))
        def client = fixture.open().batch()
        def request = fixture.preparation([fixture.member(FIRST)])

        when:
        def result = client.prepare(request)

        then:
        verifyAll {
            result == new BatchPreparing.Refused(BatchPreparationProblem.LIMIT_EXCEEDED)
            fixture.protocol.memberBudgets.size() == encodings
            fixture.protocol.boundaries.empty
            fixture.authority.consumeCalls.get() == 0
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        cap                   || encodings
        1                     || 0
        utf8(FIRST_LINE).size() || 1
    }

    def "a member encoder reporting #problem stops the file at the first member"() {
        given:
        def codec = Mock(BatchProtocol)
        def fixture = new BatchTestData(protocol: codec)
        codec.maximumLookupPages() >> 2
        def client = fixture.open().batch()
        def request = fixture.preparation()

        when:
        def result = client.prepare(request)

        then:
        1 * codec.encodeMember(request.members().first().id(), _, _) >> problem
        0 * codec.encodeMember(_, _, _)
        0 * codec.uploadFraming(_)
        result == new BatchPreparing.Refused(expected)
        fixture.authority.committedWrites().empty
        fixture.peer.requests().empty

        cleanup:
        fixture?.close()

        where:
        problem                             || expected
        BlockEncoding.Problem.BINDING_MISMATCH || BatchPreparationProblem.BINDING_MISMATCH
        BlockEncoding.Problem.INVALID          || BatchPreparationProblem.MEMBER_INVALID
        BlockEncoding.Problem.TOO_LARGE        || BatchPreparationProblem.LIMIT_EXCEEDED
    }

    def "preparation respects the receiving client's smaller construction member bound"() {
        given:
        def fixture = new BatchTestData()
        def cap = 2
        def limited = fixture.open(true, ConstructionBounds.builder().items(cap).build()).batch()
        def request = fixture.preparation([fixture.member(FIRST), fixture.member(SECOND), fixture.member('east')])

        when:
        def result = limited.prepare(request)

        then:
        verifyAll {
            result == new BatchPreparing.Refused(BatchPreparationProblem.LIMIT_EXCEEDED)
            fixture.protocol.memberBudgets.empty
            fixture.protocol.boundaries.empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "a later member cutoff cannot replace the original earlier batch cutoff"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def earliest = NOW.plusSeconds(2)
        def caller = fixture.preparation([fixture.member(FIRST, [notAfter: earliest]),
            fixture.member(SECOND, [notAfter: earliest.plusSeconds(1)])])

        when:
        def result = client.prepare(caller)

        then:
        result instanceof BatchPreparing.Prepared
        verifyAll {
            result.stage().fields().notAfter() == Optional.of(earliest)
            result.stage().fields().manifest().members().size() == 2
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "preparation rejects #memberDefect before encoding any member"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def first = fixture.member(FIRST)
        def original = first.request()
        def route = original.route()
        def second = switch (memberDefect) {
            case MemberDefect.PARTITION -> fixture.member(SECOND, [partition: CachePartition.of(utf8('other-partition'))])
            case MemberDefect.PROCESSING -> {
                def supplied = RouteSelection.builder().model(route.model()).delivery(route.delivery())
                    .processing(new ProcessingId('other-processing')).build()
                yield new BatchInput(fixture.member(SECOND).id(),
                    CallRequest.builder().route(supplied).cache(CacheIntent.DISABLED).input(original.input()).build())
            }
            case MemberDefect.RERANKING -> new BatchInput(fixture.member(SECOND).id(),
                CallRequest.builder().route(route).cache(CacheIntent.DISABLED).input(reranking()).build())
        }
        def request = fixture.preparation([first, second])

        when:
        def result = client.prepare(request)

        then:
        verifyAll {
            result == new BatchPreparing.Refused(problem)
            fixture.protocol.memberBudgets.empty
            fixture.protocol.boundaries.empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        memberDefect            || problem
        MemberDefect.PARTITION  || BatchPreparationProblem.BINDING_MISMATCH
        MemberDefect.PROCESSING || BatchPreparationProblem.BINDING_MISMATCH
        MemberDefect.RERANKING  || BatchPreparationProblem.MEMBER_INVALID
    }

    def "creation preparation refuses an oversized body without sending the original file"() {
        given:
        def fixture = new BatchTestData(model: modelWithUploadCap(1))
        def client = fixture.open().batch()
        def file = fixture.file()
        def stage = new FileCreationStage(new BatchStageId('create-limited'), Optional.empty())
        def request = client.fileCreation(file, stage)

        when:
        def result = client.prepareCreation(request)

        then:
        verifyAll {
            result == new BatchPreparing.Refused(BatchPreparationProblem.LIMIT_EXCEEDED)
            fixture.authority.consumeCalls.get() == 0
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

    }

    def "an empty member list is refused at batch preparation construction"() {
        given:
        def fixture = new BatchTestData()
        def valid = fixture.preparation()
        def builder = BatchPreparation.builder().id(valid.id()).stage(valid.stage())
        def log = new RefusalLogCapture()

        when:
        builder.members([])

        then:
        thrown(IllegalArgumentException)
        log.assertRefusal(RefusalRule.NONEMPTY.label(), 'batch members')
        fixture.protocol.memberBudgets.empty
        fixture.peer.requests().empty

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }
    }

    private enum MemberDefect {
        PARTITION, PROCESSING, RERANKING
    }

}
