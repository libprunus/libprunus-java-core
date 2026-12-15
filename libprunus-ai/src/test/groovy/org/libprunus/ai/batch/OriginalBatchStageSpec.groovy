package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.stageVariant
import static org.libprunus.ai.catalog.fixture.CatalogTestData.destination

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.identity.ExchangeId
import spock.lang.Specification

class OriginalBatchStageSpec extends Specification {
    def "changing the original account refuses remote lookup against the registered account"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def stage = fixture.uploadStage()
        def original = stage.fields().original()
        def foreign = stageVariant(original, [destination: destination('different-account')])
        fixture.authority.consume(new BatchAttempt(foreign, new ExchangeId('foreign-exchange'),
            original.manifestDigest(), stage.fields().manifest().id(), Optional.empty()))

        when:
        def refused = client.lookup(foreign, fixture.options())

        then:
        verifyAll {
            refused == new BatchLookup.Uncertain()
            foreign.stage() == original.stage()
            foreign.manifestDigest() == original.manifestDigest()
            foreign != original
            fixture.protocol.lookupRequests.empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }
}
