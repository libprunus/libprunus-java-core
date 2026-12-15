package org.libprunus.ai.outcome

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItemsAndIdentifierLength
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList

import java.time.Duration
import java.time.Instant
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.ProviderCallId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.outcome.fixture.OutcomeFacts
import org.libprunus.ai.request.ToolReference
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonString
import spock.lang.Specification

class CallOutcomeSpec extends Specification {

    def "outcomes distinguish executed answers confirmed non-execution unknown and pre-handoff stops"() {
        given:
        def log = new RefusalLogCapture(CallOutcome.packageName)
        def choice = new ToolChoice(new ToolReference('lookup', Bytes.copyOf(new byte[32])),
                new ProviderCallId('call-original'), new JsonString('harbor'))
        def choices = [choice]

        when:
        def transport = TransportEvidence.builder().build()
        def evidence = OutcomeFacts.observation(transport)
        def candidate = new CallOutcome.Answered(new ExecutedAnswer.Candidate(new Answer.Text('answer')), evidence)
        def refusedByProvider = new CallOutcome.Answered(new ExecutedAnswer.Refusal(ExecutedRefusal.PROVIDER_REFUSAL), evidence)
        def invalidOutput = new CallOutcome.Answered(new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID), evidence)
        def calls = new CallOutcome.ToolCalls(choices, evidence)
        def refused = new CallOutcome.Refused(RefusalReason.PERMISSION, evidence)
        def turnedAway = new CallOutcome.TurnedAway(new RetryAfter.Missing(), evidence)
        def uncertain = new CallOutcome.Uncertain(evidence)
        def notStarted = new CallOutcome.NotStarted()
        def stopped = new CallOutcome.StoppedBeforeHandoff(HandoffStopReason.CANCELLED)
        def redirected = new CallOutcome.Redirected(new RedirectResponse(
            new ExchangeId('redirect-exchange'), 307, ReceivedHeaders.builder(ReceptionLimits.builder().build()).build(),
            Bytes.copyOf(new byte[0]), transport, ReceptionLimits.builder().build()))
        choices.clear()

        def exercisedTypes = [candidate, calls, refused, turnedAway, uncertain, notStarted, stopped, redirected]*.class
        def permittedTypes = CallOutcome.permittedSubclasses.toList().toSet()

        then:
        verifyAll {
            !permittedTypes.isEmpty()
            permittedTypes.size() == exercisedTypes.size()
            exercisedTypes.toSet() == permittedTypes
            candidate.answer().value() == new Answer.Text('answer')
            refusedByProvider.answer().reason() == ExecutedRefusal.PROVIDER_REFUSAL
            invalidOutput.answer().problem() == OutputProblem.OUTPUT_INVALID
            calls.choices() == [choice]
            refused.reason() == RefusalReason.PERMISSION
            turnedAway.delay() == new RetryAfter.Missing()
            stopped.reason() == HandoffStopReason.CANCELLED
            redirected.response().status() == 307
            redirected.response().evidence().is(transport)
            [candidate, refusedByProvider, invalidOutput, calls, refused, turnedAway, uncertain].every {
                it.evidence().is(evidence)
            }
        }
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "tool call outcome requires a nonempty set of choices"() {
        given:
        def evidence = OutcomeFacts.observation(TransportEvidence.builder().build())

        when:
        new CallOutcome.ToolCalls([], evidence)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'At least one tool choice is required'
    }

    def "#variant requires its #subject before producing an outcome"() {
        given:
        def log = new RefusalLogCapture(CallOutcome.packageName)
        def evidence = OutcomeFacts.observation(TransportEvidence.builder().build())

        when:
        variant.create(evidence, missingFirst)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        variant          | missingFirst || subject    | message
        Variant.ANSWERED | true         || 'answer'   | 'Answer is required'
        Variant.ANSWERED | false        || 'evidence' | 'Evidence is required'
        Variant.REFUSED  | true         || 'reason'   | 'Reason is required'
        Variant.REFUSED  | false        || 'evidence' | 'Evidence is required'
        Variant.RETRY    | true         || 'delay'    | 'Delay is required'
        Variant.RETRY    | false        || 'evidence' | 'Evidence is required'
        Variant.UNCERTAIN| false        || 'evidence' | 'Evidence is required'
    }

    def "turned-away outcome retains #kind along with unrelated transport facts"() {
        given:
        def transport = TransportEvidence.builder().status(429).providerCode('quota').retryAfter(delay).build()
        def evidence = OutcomeFacts.observation(transport)

        when:
        def outcome = new CallOutcome.TurnedAway(delay, evidence)

        then:
        outcome.delay() == delay
        outcome.evidence().transport().retryAfter() == Optional.of(kind)
        outcome.evidence().transport().status() == Optional.of(429)
        outcome.evidence().transport().providerCode() == Optional.of('quota')

        where:
        delay                                                            || kind
        new RetryAfter.Valid(Duration.ofSeconds(1))                        || RetryAfterKind.VALID
        new RetryAfter.Missing()                                          || RetryAfterKind.MISSING
        new RetryAfter.Invalid()                                          || RetryAfterKind.INVALID
        RetryAfterParser.parse(['9223372036854775808'], 32, Instant.EPOCH) || RetryAfterKind.TOO_LARGE
    }

    def "turned-away outcome refuses an explicit disagreement between delay and evidence"() {
        given:
        def transport = TransportEvidence.builder().retryAfter(new RetryAfter.Invalid()).build()
        def evidence = OutcomeFacts.observation(transport)
        def log = new RefusalLogCapture(CallOutcome.packageName)

        when:
        new CallOutcome.TurnedAway(new RetryAfter.Missing(), evidence)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Retry-After kind differs from the transport evidence'
        log.assertRefusal(RefusalRule.CONSISTENCY.label(), 'retry-after evidence')
        evidence.transport().retryAfter() == Optional.of(RetryAfterKind.INVALID)

        cleanup:
        log?.close()
    }

    def "redirected outcome refuses a missing response with one DEBUG event"() {
        given:
        def log = new RefusalLogCapture(CallOutcome.packageName)

        when:
        new CallOutcome.Redirected(null)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Redirect response is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'redirect response')

        cleanup:
        log?.close()
    }

    def "tool calls refuse #scenario with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(CallOutcome.packageName)
        def evidence = OutcomeFacts.observation(TransportEvidence.builder().providerCode(PROBE).build())
        def choice = new ToolChoice(new ToolReference('lookup', Bytes.copyOf(new byte[32])),
                new ProviderCallId('call-original'), new JsonString(PROBE))

        when:
        new CallOutcome.ToolCalls(Collections.nCopies(count, choice), evidence)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule.label(), 'tool choice count')

        cleanup:
        log?.close()

        where:
        scenario           | count || message                                          | rule
        'empty choices'    | 0     || 'At least one tool choice is required'           | RefusalRule.REQUIRED
        'too many choices' | 1_025 || 'Collection exceeds the construction item limit' | RefusalRule.LIMIT_EXCEEDED
    }

    def "tool outcome retains #cap choices at its inclusive cap"() {
        given:
        def bounds = withItems(cap)
        def evidence = OutcomeFacts.observation(TransportEvidence.builder().build())
        def choice = new ToolChoice(new ToolReference('lookup', Bytes.copyOf(new byte[32])),
                new ProviderCallId('call-original'), new JsonString(PROBE))
        def choices = Collections.nCopies(cap, choice)

        when:
        def outcome = construction.invoke({ new CallOutcome.ToolCalls(choices, evidence) }, { new CallOutcome.ToolCalls(choices, evidence, bounds) })

        then:
        outcome.choices() == choices
        outcome.evidence() == evidence

        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, 1_024], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "tool outcome refuses the first choice over #cap before traversal and logs once"() {
        given:
        def bounds = withItems(cap)
        def evidence = OutcomeFacts.observation(TransportEvidence.builder().build())
        def log = new RefusalLogCapture(CallOutcome.packageName)
        def choices = unreadableList(cap + 1)

        when:
        construction.invoke({ new CallOutcome.ToolCalls(choices, evidence) }, { new CallOutcome.ToolCalls(choices, evidence, bounds) })

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'tool choice count')

        cleanup:
        log?.close()

        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, 1_024], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "tool-call outcome equality distinguishes #component across construction profiles"() {
        given:
        def bounds = withItemsAndIdentifierLength(8, 64)
        def evidence = OutcomeFacts.observation(TransportEvidence.builder().build())
        def tool = new ToolReference('lookup', Bytes.copyOf(new byte[32]))
        def choice = new ToolChoice(tool, new ProviderCallId('call-original'), new JsonString('harbor'))
        def original = new CallOutcome.ToolCalls([choice], evidence)
        def compared = switch (component) {
            case Difference.EQUIVALENT_COMPONENTS -> new CallOutcome.ToolCalls([new ToolChoice(new ToolReference('lookup', Bytes.copyOf(new byte[32])), new ProviderCallId('call-original'), new JsonString('harbor'))], OutcomeFacts.observation(TransportEvidence.builder().build()), bounds)
            case Difference.CHOICES -> new CallOutcome.ToolCalls([new ToolChoice(original.choices().first().tool(), new ProviderCallId('call-second'), new JsonString('harbor'))], original.evidence(), bounds)
            case Difference.EVIDENCE -> new CallOutcome.ToolCalls(original.choices(), OutcomeFacts.observation(TransportEvidence.builder().status(200).build()), bounds)
            case Difference.ABSENT -> null
        }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        component || equal
        Difference.EQUIVALENT_COMPONENTS || true
        Difference.CHOICES || false
        Difference.EVIDENCE || false
        Difference.ABSENT || false
    }
    private enum Difference {
        EQUIVALENT_COMPONENTS,
        CHOICES,
        EVIDENCE,
        ABSENT
    }
    private enum Variant {
        ANSWERED, REFUSED, RETRY, UNCERTAIN

        CallOutcome create(Observation evidence, boolean missingFirst) {
            def observation = missingFirst ? evidence : null
            switch (this) {
                case ANSWERED -> new CallOutcome.Answered(missingFirst ? null : new ExecutedAnswer.Candidate(new Answer.Text('kite')), observation)
                case REFUSED -> new CallOutcome.Refused(missingFirst ? null : RefusalReason.PERMISSION, observation)
                case RETRY -> new CallOutcome.TurnedAway(missingFirst ? null : new RetryAfter.Missing(), observation)
                case UNCERTAIN -> new CallOutcome.Uncertain(observation)
            }
        }
    }
}
