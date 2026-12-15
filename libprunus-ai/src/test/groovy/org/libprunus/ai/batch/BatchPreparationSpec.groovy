package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.identity.BatchId
import org.libprunus.ai.identity.BatchStageId
import spock.lang.Specification

class BatchPreparationSpec extends Specification {
    def "a consumed preparation builder cannot replace the ordered input already granted to prepare"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def supplied = [fixture.member(SECOND), fixture.member(FIRST)]
        def builder = BatchPreparation.builder().id(new BatchId('original-batch')).stage(new BatchStageId('original-upload'))
            .members(supplied)
        def built = builder.build()

        when:
        builder.members(supplied.reverse())
        builder.build()

        then:
        thrown(IllegalStateException)
        built.members() == supplied
        fixture.peer.requests().empty

        when:
        def prepared = client.prepare(built)

        then:
        prepared instanceof BatchPreparing.Prepared
        prepared.stage().fields().manifest().members()*.id() == supplied*.id()
        fixture.authority.committedWrites().empty

        cleanup:
        fixture?.close()
    }
}
