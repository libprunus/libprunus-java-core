package org.libprunus.ai.logging

import static org.libprunus.ai.admission.fixture.AdmissionTestData.AVAILABLE_BUDGET
import static org.libprunus.ai.admission.fixture.AdmissionTestData.admission
import static org.libprunus.ai.admission.fixture.AdmissionTestData.heldReservation
import static org.libprunus.ai.admission.fixture.AdmissionTestData.window
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withIdentifierLength
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.request.fixture.RequestTestData.utf8
import static org.libprunus.ai.routing.fixture.RoutingTestData.endpointBuilder
import static org.libprunus.ai.routing.fixture.RoutingTestData.proxyTarget
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList

import ch.qos.logback.classic.Level
import java.net.URI
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.libprunus.ai.admission.AdmissionDecision
import org.libprunus.ai.admission.AdmissionRequest
import org.libprunus.ai.admission.CallReservation
import org.libprunus.ai.admission.HostCallAdmission
import org.libprunus.ai.admission.ReservationOutcome
import org.libprunus.ai.admission.SendCapacityPool
import org.libprunus.ai.admission.fixture.TestCancellationSignal
import org.libprunus.ai.catalog.AdapterName
import org.libprunus.ai.catalog.SearchCapabilities
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.identity.CredentialSourceId
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.request.Embedding
import org.libprunus.ai.request.InstructionBindings
import org.libprunus.ai.request.InstructionVersion
import org.libprunus.ai.request.SearchRequest
import org.libprunus.ai.request.VersionedText
import org.libprunus.ai.routing.CachePartition
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.ai.wire.Header
import spock.lang.Specification

class RefusalLoggingIntegrationSpec extends Specification {
    private static final long WORKER_BUDGET_SECONDS = 2L
    def "endpoint registration refuses #scenario with one redacted DEBUG event"() {
        given:
        def builder = endpointBuilder(fields)
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def refusal = thrown(exception)
        refusal.message == message
        log.assertRefusal(rule, subject)
        for (String probe : expectedProbes) {
            log.assertProbeAbsent(probe)
        }

        cleanup:
        log?.close()

        where:
        scenario            | fields                                                        || exception                | message                                                  | rule                | subject | expectedProbes
        'origin syntax'     | [origin: URI.create('https://example.org/?probe=' + (PROBE + '-origin'))]   || IllegalArgumentException | 'Invalid endpoint origin'                                | RefusalRule.INVALID_SYNTAX.label()            | 'endpoint origin' | [PROBE]
        'connect timeout'   | [connectTimeout: Duration.ZERO]                               || IllegalArgumentException | 'Connect timeout must be positive'                       | RefusalRule.POSITIVE.label()          | 'connect timeout' | []
    }

    def "registration with plaintext HTTP credentials and explicit proxy emits no refusals"() {
        given:
        def log = new RefusalLogCapture()
        def origin = URI.create('http://example.org')
        def source = new CredentialSourceId(PROBE + '-source')
        def proxy = proxyTarget()
        def builder = endpointBuilder(origin: origin, credentialSource: source, proxy: proxy)

        when:
        def endpoint = builder.build()

        then:
        endpoint.origin() == origin
        endpoint.proxy() == Optional.of(proxy)
        endpoint.credentialSource() == Optional.of(source)
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "building an endpoint registration retains its origin without logging a refusal"() {
        given:
        def builder = endpointBuilder()
        def log = new RefusalLogCapture()

        when:
        def original = builder.build()

        then:
        verifyAll {
            original.origin() == URI.create('https://example.org')
            log.events.isEmpty()
        }

        cleanup:
        log?.close()
    }

    def "rebuilding a spent registration is refused and logs one lifecycle event"() {
        given:
        def builder = spentBuilder(endpointBuilder())
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
        log.assertRefusal(RefusalRule.BUILDER_LIFECYCLE.label(), 'endpoint registration')

        cleanup:
        log?.close()
    }

    def "opaque bytes beyond the default partition cap appear in neither event arguments nor output"() {
        given:
        def log = new RefusalLogCapture()
        def content = utf8(PROBE + 'x' * 1_024)

        when:
        CachePartition.of(content)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Cache partition exceeds the byte limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'cache partition', PROBE)

        cleanup:
        log?.close()
    }

    def "unpaired request text refuses an embedding with no submitted text in the event"() {
        given:
        def log = new RefusalLogCapture()
        def input = PROBE + String.valueOf((char) 0xD800)

        when:
        new Embedding([input], Optional.empty())

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Text contains an unpaired surrogate'
        log.assertRefusal(RefusalRule.UNPAIRED_SURROGATE.label(), 'text', PROBE)

        cleanup:
        log?.close()
    }

    def "an adapter name refused by the selected profile names the adapter name field"() {
        given:
        def bounds = withIdentifierLength(8)
        def log = new RefusalLogCapture()

        when:
        new AdapterName(PROBE, bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid registered identifier'
        log.assertRefusal(RefusalRule.UTF16_LENGTH_LIMIT.label(), 'adapter name', PROBE)

        cleanup:
        log?.close()
    }

    def "embedding over the shared item cap emits one refusal before traversal"() {
        given:
        def input = unreadableList(1_025)
        def log = new RefusalLogCapture()

        when:
        new Embedding(input, Optional.empty())

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'embedding inputs')

        cleanup:
        log?.close()
    }

    def "a manifest conflict refuses two bindings for the same version without logging either text"() {
        given:
        def version = new InstructionVersion(PROBE + '-version')
        def initial = new VersionedText(version, PROBE + '-first')
        def conflicting = new VersionedText(version, PROBE + '-second')
        def log = new RefusalLogCapture()

        when:
        InstructionBindings.of([initial, conflicting])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Instruction version binds different UTF-8 text'
        log.assertRefusal(RefusalRule.BINDING_CONFLICT.label(), 'instruction manifest', initial.text(), conflicting.text(), version.text())

        cleanup:
        log?.close()
    }

    def "forcing search with #scenario emits one refusal for the owning subject"() {
        given:
        def log = new RefusalLogCapture()

        when:
        switch (scenario) {
            case ForcedSearchRefusal.OFF -> new SearchRequest.Forced(SearchMode.OFF, new SearchDomains.All())
            case ForcedSearchRefusal.EMPTY_COVERAGE -> SearchCapabilities.builder().domains([:]).canForceSearch(true).build()
            default -> throw new AssertionError(scenario)
        }

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        scenario         || rule       | subject | message
        ForcedSearchRefusal.OFF            || RefusalRule.ACTIVE_MODE | 'search mode' | 'Forced search requires an active mode'
        ForcedSearchRefusal.EMPTY_COVERAGE || RefusalRule.ACTIVE_DOMAIN_COVERAGE | 'search coverage' | 'Forced search requires active domain coverage'
    }

    def "caller-selected admission immediately returns a typed denial with one event when #cause"() {
        given:
        def host = HostCallAdmission.create(SendCapacityPool.create(1))
        def request = admission()
        def cancellation = new TestCancellationSignal()
        def held = cause.prepare(host, request, cancellation)
        def log = new RefusalLogCapture()

        when:
        def decision = host.acquire(request, window(budget), cancellation)

        then:
        decision instanceof AdmissionDecision.Denied
        log.assertRefusal(rule.label(), 'admission')

        cleanup:
        log?.close()
        held?.close()

        where:
        cause                    | budget           || rule
        AdmissionDenial.CAPACITY | AVAILABLE_BUDGET || RefusalRule.CAPACITY
        AdmissionDenial.CANCELLED | AVAILABLE_BUDGET || RefusalRule.CANCELLATION
        AdmissionDenial.EXPIRED  | Duration.ZERO    || RefusalRule.WINDOW
    }

    def "admission can grant without a refusal event on an eligible pool"() {
        given:
        def host = HostCallAdmission.create(SendCapacityPool.create(1))
        def request = admission()
        def log = new RefusalLogCapture()

        when:
        def next = host.acquire(request, window(), CancellationSignal.none())

        then:
        next instanceof AdmissionDecision.Granted
        log.events.isEmpty()

        cleanup:
        log?.close()
        if (next instanceof AdmissionDecision.Granted) {
            next.reservation().finish(ReservationOutcome.NOT_HANDED_OFF)
        }

    }

    def "invalid header value emits exactly one event at DEBUG"() {
        given:
        def builder = Header.builder().name('X-Trace')
        def log = new RefusalLogCapture()

        when:
        builder.value(PROBE + '\n')

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid header value'
        log.assertRefusal(RefusalRule.INVALID_SYNTAX.label(), 'header value', PROBE)

        cleanup:
        log?.close()
    }

    def "turning off DEBUG suppresses the normal format refusal without changing its exception"() {
        given:
        def builder = Header.builder().name('X-Trace')
        def log = new RefusalLogCapture(Header.packageName, Level.INFO)

        when:
        builder.value(PROBE + '\n')

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid header value'
        log.events.isEmpty()

        cleanup:
        log?.close()
    }
    def "a refusal capture records just the current case when a separate worker logs to the same logger"() {
        given:
        def log = new RefusalLogCapture()
        def worker = Executors.newSingleThreadExecutor()

        when:
        worker.submit({
            RuleRefusal.record(RefusalRule.CONSTRAINT, 'other case')
        } as Runnable).get(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS)
        RuleRefusal.record(RefusalRule.CONSTRAINT, 'current case')

        then:
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'current case')

        cleanup:
        log?.close()
        worker?.close()
    }

    def "a refusal capture accepts a marked worker and ignores an unmarked worker on the same logger"() {
        given:
        def unrelated = Executors.newSingleThreadExecutor()
        unrelated.submit({} as Runnable).get(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS)
        def log = RefusalLogCapture.includingCaseWorkers(RuleRefusal)
        def worker = Executors.newSingleThreadExecutor()

        when:
        unrelated.submit({
            RuleRefusal.record(RefusalRule.CONSTRAINT, 'unrelated case')
        } as Runnable).get(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS)
        worker.submit({
            RuleRefusal.record(RefusalRule.CONSTRAINT, 'case worker')
        } as Runnable).get(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS)

        then:
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'case worker')

        cleanup:
        log?.close()
        worker?.close()
        unrelated?.close()
    }
    def "a redaction assertion requires at least one supplied probe even when a refusal was captured"() {
        given:
        def log = new RefusalLogCapture()
        RuleRefusal.record(RefusalRule.CONSTRAINT, 'sample subject')

        when:
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'sample subject', [] as String[])

        then:
        thrown(AssertionError)

        cleanup:
        log?.close()
    }

    private enum ForcedSearchRefusal {
        OFF, EMPTY_COVERAGE
    }

    private enum AdmissionDenial {
        CAPACITY, CANCELLED, EXPIRED

        CallReservation prepare(HostCallAdmission host, AdmissionRequest request, TestCancellationSignal cancellation) {
            switch (this) {
                case CAPACITY: return heldReservation(host, request)
                case CANCELLED:
                    cancellation.cancel()
                    return null
                case EXPIRED: return null
            }
            throw new AssertionError(this)
        }
    }
}
