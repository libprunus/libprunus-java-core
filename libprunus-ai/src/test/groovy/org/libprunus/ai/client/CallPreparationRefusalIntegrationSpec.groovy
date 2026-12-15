package org.libprunus.ai.client

import static org.libprunus.ai.catalog.fixture.CatalogTestData.identity
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.request.CommittedHistory
import org.libprunus.ai.request.ToolOffer
import spock.lang.AutoCleanup
import spock.lang.Specification

class CallPreparationRefusalIntegrationSpec extends Specification {
    private static final ExchangeId EXCHANGE = new ExchangeId('recorded-exchange')
    private enum Restoration { ABSENT_PLAN, UNREGISTERED_ROUTE }

    @AutoCleanup StandaloneCalls host = new StandaloneCalls()
    @AutoCleanup StandaloneCalls foreignHost = new StandaloneCalls()

    def 'a call frozen by another client is refused once as unavailable history without a request marker'() {
        given:
        def foreignClient = foreignHost.client(continuations: true)
        def call = foreignClient.prepare(foreignHost.request(partition: RefusalLogCapture.PROBE)).call()
        def result = foreignClient.send(call, SendOptions.builder().window(foreignHost.time.original()).build())
        def commit = HistoryCommitRequest.builder().prior(CommittedHistory.empty()).call(call).result(result).build()
        def client = host.client()
        def log = new RefusalLogCapture()

        when:
        def committed = client.commit(commit)

        then:
        verifyAll {
            committed == new HistoryCommit.Refused(PreparationProblem.HISTORY_UNAVAILABLE, HistoryRefusal.REQUEST)
            host.peer.requests().isEmpty()
        }
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), PreparationProblem.HISTORY_UNAVAILABLE.name(), RefusalLogCapture.PROBE)

        cleanup:
        log?.close()
    }

    def 'restoring #scenario is refused once with the delegated or absent-plan problem and no evidence marker'() {
        given:
        def model = scenario == Restoration.ABSENT_PLAN ? identity('neighbor', 'original') : host.identity
        def delivery = scenario == Restoration.UNREGISTERED_ROUTE ? Delivery.STREAM : Delivery.SINGLE
        def selection = host.request(model: model, delivery: delivery).route()
        def shape = new EffectiveShape.Generation(new AnswerFormat.Text(), new ToolOffer.AnswerOnly())
        def evidence = new OriginalDecodingEvidence(EXCHANGE, new ProtocolDecodingEvidence(utf8(RefusalLogCapture.PROBE)))
        def request = new DecodingRestoreRequest(selection, shape, new DecodingBindings([:], []), evidence)
        def client = host.client()
        def log = new RefusalLogCapture()

        when:
        def restoration = client.restoreDecoding(request)

        then:
        restoration == new DecodingRestoration.Refused(problem)
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), problem.name(), RefusalLogCapture.PROBE)

        cleanup:
        log?.close()

        where:
        scenario                      || problem
        Restoration.ABSENT_PLAN        || PreparationProblem.HISTORY_UNAVAILABLE
        Restoration.UNREGISTERED_ROUTE || PreparationProblem.CALL_INVALID
    }

    def 'preparing a call on an unregistered route is refused once as unsupported without a request marker'() {
        given:
        def client = host.client()
        def log = new RefusalLogCapture()

        when:
        def result = client.prepare(host.request(delivery: Delivery.STREAM, partition: RefusalLogCapture.PROBE))

        then:
        verifyAll {
            result == new Preparation.Refused(PreparationProblem.CAPABILITY_UNSUPPORTED)
            host.peer.requests().isEmpty()
        }
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), PreparationProblem.CAPABILITY_UNSUPPORTED.name(), RefusalLogCapture.PROBE)

        cleanup:
        log?.close()
    }
}
