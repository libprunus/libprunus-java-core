package org.libprunus.ai.batch

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.identity.BatchStageId
import spock.lang.Specification

class FrozenBatchStageSpec extends Specification {
    def "the file creation stage retains its input file but has a distinct original stage ID"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def file = fixture.file()
        def requested = new FileCreationStage(new BatchStageId('distinct-creation'), Optional.empty())

        when:
        def result = client.prepareCreation(client.fileCreation(file, requested))

        then:
        result instanceof BatchPreparing.Prepared
        def stage = result.stage()
        verifyAll {
            stage instanceof FrozenBatchStage.FileCreation
            stage.fields().original().kind() == BatchStageKind.FILE_CREATION
            stage.fields().original().stage() == requested.id()
            stage.fields().original().stage() != file.upload().stage()
            stage.fields().original().destination() == file.upload().destination()
            stage.file().id() == file.id()
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }
}
