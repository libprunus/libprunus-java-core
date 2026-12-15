package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*

import org.libprunus.ai.batch.fixture.BatchTestData
import spock.lang.Specification

class BatchPreparingSpec extends Specification {
    def "a refused preparation does not retain a partial writable stage"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def first = fixture.member(FIRST)
        def second = fixture.member(SECOND)
        def duplicated = fixture.preparation([first, new BatchInput(first.id(), second.request())])

        when:
        def refusal = client.prepare(duplicated)
        def prepared = client.prepare(fixture.preparation([first, second]))

        then:
        verifyAll {
            refusal == new BatchPreparing.Refused(BatchPreparationProblem.DUPLICATE_MEMBER)
            prepared instanceof BatchPreparing.Prepared
            prepared.stage().manifest().members()*.id() == [first.id(), second.id()]
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }
}
