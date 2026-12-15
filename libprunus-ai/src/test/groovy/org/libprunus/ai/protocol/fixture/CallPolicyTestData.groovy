package org.libprunus.ai.protocol.fixture

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.identity.fixture.IdentityTestData.destination
import static org.libprunus.ai.wire.fixture.WireTestData.frozenRequest

import java.time.Duration
import java.util.function.BiConsumer
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.clock.CallWindow
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.ModelKey
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.protocol.CallPolicy
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt
import org.libprunus.ai.wire.Header

final class CallPolicyTestData {
    static OriginalAttempt.Builder originalAttempt() {
        OriginalAttempt.builder(PROFILE).exchange(new ExchangeId('policy-exchange'))
            .model(new ModelKey('policy-model'))
            .route(new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('policy-processing')))
            .operation(AdmissionOperation.SINGLE).destination(destination()).request(frozenRequest())
            .window(CallWindow.starting(Duration.ofSeconds(1))).cancellation(CancellationSignal.none())
    }

    static void assertSingleHeader(List<String> values, String expected) {
        assert values.size() == 1
        assert values == [expected]
    }

    enum Field implements CallPolicy.Field {
        ACCOUNT('X-Call-Account', CallPolicy.Presence.REQUIRED),
        REQUEST('X-Call-Request', CallPolicy.Presence.OPTIONAL)

        private final String header
        private final CallPolicy.Presence presence

        Field(String header, CallPolicy.Presence presence) {
            this.header = header
            this.presence = presence
        }

        String headerName() { header }
        CallPolicy.Presence presence() { presence }
    }

    static final class Policy<C> extends CallPolicy<C, CallPolicyTestData.Field> {
        private final BiConsumer<C, CallPolicy.Sink<CallPolicyTestData.Field>> writer

        Policy(Class<CallPolicyTestData.Field> fields, ConstructionBounds bounds,
               BiConsumer<C, CallPolicy.Sink<CallPolicyTestData.Field>> writer, Header... fixed) {
            super(fields, bounds, fixed)
            this.writer = writer
        }

        @Override
        protected void write(C values, CallPolicy.Sink<CallPolicyTestData.Field> sink) {
            writer.accept(values, sink)
        }
    }
}
