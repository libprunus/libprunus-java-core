package org.libprunus.ai.client

import static org.libprunus.ai.batch.fixture.BatchTestData.UPLOAD_BODY
import static org.libprunus.ai.client.fixture.StandaloneCalls.COUNT
import static org.libprunus.ai.client.fixture.StandaloneCalls.COUNT_PATH
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.outcome.HandoffStopReason.ADMISSION
import static org.libprunus.ai.protocol.fixture.CallPolicyTestData.assertSingleHeader

import org.libprunus.ai.batch.BatchOptions
import org.libprunus.ai.batch.BatchSubmission
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.InputTokenCountOutcome
import org.libprunus.ai.protocol.CallPolicy
import org.libprunus.ai.protocol.fixture.CallPolicyTestData.Field
import org.libprunus.ai.protocol.fixture.CallPolicyTestData.Policy
import org.libprunus.ai.wire.Header
import org.libprunus.core.credential.CredentialSource
import org.libprunus.json.JsonNumber
import spock.lang.Specification

class ModelClientCallPolicyIntegrationSpec extends Specification {
    private static final Header FIXED = Header.builder(PROFILE).name('X-Client-Tag').value('fixture').build()
    private static final Values VALUES = new Values('example-account', 'example-request')

    def 'the #entry exchange sends fixed and offered headers while leaving the frozen request unchanged'() {
        given:
        def host = new StandaloneCalls()
        def policy = policyWithValues()
        def client = host.open(host.builder(counting: true).callPolicy(policyWithValues()).callPolicy(policy))
        def frozen = client.prepare(host.request()).call()
        def headers = frozen.request().headers()
        def options = SendOptions.builder().window(host.time.original()).callValues(policy, VALUES).build()

        when:
        def outcome = switch (entry) {
            case Entry.SEND -> client.send(frozen, options).outcome()
            case Entry.COUNT -> client.countInputTokens(frozen, options).outcome()
        }

        then:
        def requests = host.peer.requests()
        requests.size() == 1
        def request = requests.first()
        verifyAll {
            outcomeType.isInstance(outcome)
            if (entry == Entry.COUNT) {
                assert outcome.inputTokens() == new JsonNumber(COUNT)
            }
            requests*.path() == [path]
            assertSingleHeader(request.values(FIXED.name()), FIXED.value())
            assertSingleHeader(request.values(Field.ACCOUNT.headerName()), VALUES.account())
            assertSingleHeader(request.values(Field.REQUEST.headerName()), VALUES.request())
            requests*.body() == [frozen.request().body()]
            frozen.request().headers().is(headers)
            headers.empty
        }

        cleanup:
        host?.close()

        where:
        entry       || path       | outcomeType
        Entry.SEND  || '/generate' | CallOutcome.Answered
        Entry.COUNT || COUNT_PATH  | InputTokenCountOutcome.Counted
    }

    def 'a batch upload sends fixed and offered headers on the exchange and preserves its member lines'() {
        given:
        def policy = policyWithValues()
        def batch = new BatchTestData(callPolicy: policy)
        def client = batch.open().batch()
        def stage = batch.uploadStage()
        def options = BatchOptions.builder().window(batch.options().window()).callValues(policy, VALUES).build()
        batch.acceptWrite('/upload')

        when:
        def result = client.upload(stage, options)

        then:
        def requests = batch.peer.requests()
        requests.size() == 1
        def request = requests.first()
        verifyAll {
            result.outcome() instanceof BatchSubmission.Accepted
            requests*.path() == ['/upload']
            assertSingleHeader(request.values(FIXED.name()), FIXED.value())
            assertSingleHeader(request.values(Field.ACCOUNT.headerName()), VALUES.account())
            assertSingleHeader(request.values(Field.REQUEST.headerName()), VALUES.request())
            requests*.bodyText() == [UPLOAD_BODY]
        }

        cleanup:
        batch?.close()
    }

    def 'an optional-only policy with no offered values sends just the fixed headers without invoking its writer'() {
        given:
        def host = new StandaloneCalls()
        def writes = []
        def policy = new OptionalPolicy(writes)
        def client = host.open(host.builder().callPolicy(policy))
        def options = SendOptions.builder().window(host.time.original()).build()

        when:
        def result = client.send(client.prepare(host.request()).call(), options)

        then:
        def requests = host.peer.requests()
        requests.size() == 1
        def request = requests.first()
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            assertSingleHeader(request.values(FIXED.name()), FIXED.value())
            request.values(OptionalField.REQUEST.headerName()).empty
            writes.empty
        }

        cleanup:
        host?.close()
    }

    def 'a #presence optional value produces no header while the fixed and required values reach the peer'() {
        given:
        def host = new StandaloneCalls()
        def policy = new Policy<Values>(Field, PROFILE, { Values values, CallPolicy.Sink<Field> sink ->
            sink.put(Field.ACCOUNT, values.account())
            switch (presence) {
                case OptionalValue.NULL -> sink.put(Field.REQUEST, values.request())
                case OptionalValue.OMITTED -> { }
            }
        }, FIXED)
        def client = host.open(host.builder().callPolicy(policy))
        def options = SendOptions.builder().window(host.time.original())
            .callValues(policy, new Values(VALUES.account(), null)).build()

        when:
        def result = client.send(client.prepare(host.request()).call(), options)

        then:
        def requests = host.peer.requests()
        requests.size() == 1
        def request = requests.first()
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            assertSingleHeader(request.values(FIXED.name()), FIXED.value())
            assertSingleHeader(request.values(Field.ACCOUNT.headerName()), VALUES.account())
            request.values(Field.REQUEST.headerName()).empty
        }

        cleanup:
        host?.close()

        where:
        presence << OptionalValue.values()
    }

    def '#entry with #description stops at admission without borrowing a credential or reaching the peer'() {
        given:
        def host = new StandaloneCalls()
        def credentials = Mock(CredentialSource)
        def builder = host.builder(credentials: credentials, counting: entry == Entry.COUNT)
        def policy = new Policy<Values>(Field, PROFILE, { Values policyValues, CallPolicy.Sink<Field> sink ->
            switch (refusal) {
                case Refusal.REQUIRED_OMITTED -> { }
                case Refusal.WRITER_FAILED -> throw new IllegalStateException('Call context unavailable')
                case Refusal.NO_VALUES, Refusal.REQUIRED_NULL, Refusal.NO_REGISTRATION, Refusal.OTHER_INSTANCE ->
                    sink.put(Field.ACCOUNT, policyValues.account())
            }
            sink.put(Field.REQUEST, policyValues.request())
        }, FIXED)
        if (refusal != Refusal.NO_REGISTRATION) {
            builder.callPolicy(policy)
        }
        def client = host.open(builder)
        def offered = refusal == Refusal.OTHER_INSTANCE ? policyWithValues() : policy
        def values = refusal == Refusal.REQUIRED_NULL ? new Values(null, VALUES.request()) : VALUES
        def options = SendOptions.builder().window(host.time.original())
        if (refusal != Refusal.NO_VALUES) {
            options.callValues(offered, values)
        }
        def frozen = client.prepare(host.request()).call()
        def sendOptions = options.build()

        when:
        def result = switch (entry) {
            case Entry.SEND -> client.send(frozen, sendOptions)
            case Entry.COUNT -> client.countInputTokens(frozen, sendOptions)
        }

        then:
        0 * credentials.useOnce(_, _)
        verifyAll {
            result.outcome() == expectedOutcome
            result.handoff() instanceof HandoffEvidence.Unproven
            host.peer.connectionCount() == 0
            host.peer.requests().empty
        }

        cleanup:
        host?.close()

        where:
        refusal                  || description
        Refusal.NO_VALUES        || 'no values for a policy with a required field'
        Refusal.REQUIRED_NULL    || 'null put for a required field'
        Refusal.REQUIRED_OMITTED || 'omitted put for a required field'
        Refusal.NO_REGISTRATION  || 'values offered to a client without a policy'
        Refusal.OTHER_INSTANCE   || 'values offered for another policy instance'
        Refusal.WRITER_FAILED    || 'writer throwing IllegalStateException'

        combined:
        entry       || expectedOutcome
        Entry.SEND  || new CallOutcome.StoppedBeforeHandoff(ADMISSION)
        Entry.COUNT || new InputTokenCountOutcome.StoppedBeforeHandoff(ADMISSION)
    }

    private static Policy<Values> policyWithValues() {
        new Policy<Values>(Field, PROFILE, { Values values, CallPolicy.Sink<Field> sink ->
            sink.put(Field.ACCOUNT, values.account())
            sink.put(Field.REQUEST, values.request())
        }, FIXED)
    }

    private record Values(String account, String request) {}

    private enum Entry { SEND, COUNT }
    private enum OptionalValue { NULL, OMITTED }
    private enum Refusal { NO_VALUES, REQUIRED_NULL, REQUIRED_OMITTED, NO_REGISTRATION, OTHER_INSTANCE, WRITER_FAILED }

    private static final class OptionalPolicy extends CallPolicy<String, OptionalField> {
        private final List<String> writes

        OptionalPolicy(List<String> writes) {
            super(OptionalField, PROFILE, FIXED)
            this.writes = writes
        }

        @Override
        protected void write(String value, CallPolicy.Sink<OptionalField> sink) {
            writes << value
            sink.put(OptionalField.REQUEST, value)
        }
    }

    private enum OptionalField implements CallPolicy.Field {
        REQUEST

        String headerName() { Field.REQUEST.headerName() }
        CallPolicy.Presence presence() { CallPolicy.Presence.OPTIONAL }
    }
}
