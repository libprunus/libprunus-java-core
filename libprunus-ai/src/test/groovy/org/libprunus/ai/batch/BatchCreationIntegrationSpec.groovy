package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.outcome.HandoffStopReason.BATCH_ATTEMPT_CONSUMPTION_CLOSED

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.outcome.HandoffEvidence
import spock.lang.Specification

class BatchCreationIntegrationSpec extends Specification {
    def "two stage IDs cannot create the same logical file batch twice"() {
        given:
        def fixture = new BatchTestData()
        def original = fixture.open()
        def stage = fixture.creationStage()
        def sibling = fixture.creationStage('17', 'create-sibling')
        fixture.acceptWrite('/create')

        when:
        def accepted = original.batch().createFile(stage, fixture.options())
        closeSender(original)
        def duplicate = fixture.open().batch().createFile(sibling, fixture.options())

        then:
        verifyAll {
            accepted.outcome() instanceof BatchSubmission.Accepted
            duplicate.outcome() == new BatchSubmission.StoppedBeforeHandoff(BATCH_ATTEMPT_CONSUMPTION_CLOSED)
            duplicate.handoff() == new HandoffEvidence.Unproven()
            fixture.authority.committedWrites()*.original() == [stage.fields().original()]
            fixture.authority.committedWrites()[0].originalUpload().orElseThrow().id() == stage.file().id()
            fixture.peer.requests()*.bodyText() == ['{"file":"file-17"}']
        }

        cleanup:
        fixture?.close()
    }

    def "identical inputs for two logical batches can each create once in #order order"() {
        given:
        def fixture = new BatchTestData()
        def clients = [fixture.open().batch(), fixture.open().batch()]
        def stages = [fixture.creationStage('17', 'create-17'), fixture.creationStage('18', 'create-18')]
        fixture.acceptWrite('/create', 'first')
        fixture.acceptWrite('/create', 'second')

        when:
        def accepted = order.collect { clients[it].createFile(stages[it], fixture.options()) }
        def replay = order.reverse().collect { clients[it].createFile(stages[it], fixture.options()) }

        then:
        verifyAll {
            accepted.every { it.outcome() instanceof BatchSubmission.Accepted }
            accepted*.handoff()*.exchange().toSet().size() == 2
            replay*.outcome() == [new BatchSubmission.StoppedBeforeHandoff(BATCH_ATTEMPT_CONSUMPTION_CLOSED)] * 2
            fixture.authority.committedWrites()*.batch() == order.collect { stages[it].fields().manifest().id() }
            fixture.peer.requests()*.bodyText() == ['{"file":"file-17"}', '{"file":"file-17"}']
        }

        cleanup:
        fixture?.close()

        where:
        order << [[0, 1], [1, 0]]
    }
}
