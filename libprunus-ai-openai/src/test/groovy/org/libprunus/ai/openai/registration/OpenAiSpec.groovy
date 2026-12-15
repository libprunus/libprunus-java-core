package org.libprunus.ai.openai.registration

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.BATCH_ROUTE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.registration

import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.catalog.RetentionMechanism
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.openai.responses.ResponsesProtocol
import org.libprunus.ai.protocol.BatchProtocol
import org.libprunus.ai.protocol.ProtocolCompiler
import spock.lang.Specification

class OpenAiSpec extends Specification {
    private static final OperationRoute SINGLE_ROUTE =
        new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('selected'))

    def 'the published provider attaches file batch operations and the disposal protocol to a batch route'() {
        when:
        def plan = ProtocolCompiler.compile([OpenAi.protocols()], [registration(BATCH_ROUTE, Optional.empty())], PROFILE)
            .plans().first()

        then:
        verifyAll {
            plan.batchOperations() == [AdmissionOperation.UPLOAD, AdmissionOperation.FILE_CREATION] as Set
            plan.batchProtocol(BATCH_ROUTE).orElseThrow() instanceof BatchProtocol.Disposal
            OpenAi.protocols().protocols().count { it.text() == 'openai-responses' } == 1
        }
    }

    def 'the published provider leaves a single-delivery route without batch operations or protocol'() {
        when:
        def plan = ProtocolCompiler.compile([OpenAi.protocols()], [registration(SINGLE_ROUTE, Optional.empty())], PROFILE)
            .plans().first()

        then:
        verifyAll {
            plan.batchOperations().empty
            plan.batchProtocol(SINGLE_ROUTE).empty
        }
    }

    def 'a batch route without remote file retention facts is refused'() {
        when:
        ProtocolCompiler.compile([OpenAi.protocols()],
            [registration(BATCH_ROUTE, Optional.of(RetentionMechanism.REMOTE_FILE))], PROFILE)

        then:
        thrown(IllegalArgumentException)
    }

    def 'the Responses provider compiled alone refuses a batch route'() {
        when:
        ResponsesProtocol.provider().compile(registration(BATCH_ROUTE, Optional.empty()))

        then:
        thrown(IllegalArgumentException)
    }

    def 'registering the Responses provider beside the published provider fails on the shared identifier'() {
        when:
        ProtocolCompiler.compile([OpenAi.protocols(), ResponsesProtocol.provider()],
            [registration(SINGLE_ROUTE, Optional.empty())], PROFILE)

        then:
        thrown(IllegalArgumentException)
    }
}
