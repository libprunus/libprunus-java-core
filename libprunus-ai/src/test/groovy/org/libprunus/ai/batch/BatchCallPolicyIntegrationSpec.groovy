package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.FILE
import static org.libprunus.ai.batch.fixture.BatchTestData.RESULT_PATH
import static org.libprunus.ai.batch.fixture.BatchTestData.STATUS_PATH
import static org.libprunus.ai.batch.fixture.BatchTestData.originalAttempt
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.outcome.HandoffStopReason.ADMISSION
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.response
import static org.libprunus.ai.protocol.fixture.CallPolicyTestData.assertSingleHeader

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.RemoteFileId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.protocol.BatchProtocol
import org.libprunus.ai.protocol.CallPolicy
import org.libprunus.ai.protocol.fixture.CallPolicyTestData.Field
import org.libprunus.ai.protocol.fixture.CallPolicyTestData.Policy
import org.libprunus.ai.wire.Header
import spock.lang.Specification

class BatchCallPolicyIntegrationSpec extends Specification {
    private static final Header FIXED = Header.builder(PROFILE).name('X-Client-Tag').value('fixture').build()
    private static final String ACCOUNT = 'example-account'

    def 'batch #entry completes with the fixed and offered call headers on its exchange'() {
        given:
        def policy = callPolicy()
        def fixture = new BatchTestData(callPolicy: policy)
        def client = fixture.open().batch()
        def deletions = []
        def scenario = scenarioFor(entry, fixture, client, deletions)
        def options = BatchOptions.builder().window(fixture.options().window()).callValues(policy, ACCOUNT).build()

        when:
        def outcome = scenario.exchange().call(options)

        then:
        def requests = fixture.peer.requests()
        requests.size() == 1
        def request = requests.first()
        verifyAll {
            entry.successType.isInstance(outcome)
            if (entry == Entry.CLEANUP) {
                assert outcome == BatchCleanup.State.VERIFIED
                assert deletions.size() == 1
            }
            request.path() == scenario.path()
            assertSingleHeader(request.values(FIXED.name()), FIXED.value())
            assertSingleHeader(request.values(Field.ACCOUNT.headerName()), ACCOUNT)
            request.values(Field.REQUEST.headerName()).empty
        }

        cleanup:
        fixture?.close()

        where:
        entry << Entry.values().findAll { it != Entry.UPLOAD }
    }

    def 'batch #entry refuses values offered for another policy before a request or an authority write'() {
        given:
        def fixture = new BatchTestData(callPolicy: callPolicy())
        def client = fixture.open().batch()
        def deletions = []
        def scenario = scenarioFor(entry, fixture, client, deletions)
        def options = BatchOptions.builder().window(fixture.options().window()).callValues(callPolicy(), ACCOUNT).build()
        def writeClaims = fixture.authority.consumeCalls.get()
        def acceptances = fixture.authority.acceptanceCalls.get()
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        def outcome = scenario.exchange().call(options)

        then:
        verifyAll {
            outcome == entry.refusal
            log.assertRefusal(RefusalRule.BINDING.label(), 'call policy')
            fixture.peer.connectionCount() == 0
            fixture.peer.requests().empty
            fixture.authority.consumeCalls.get() == writeClaims
            fixture.authority.acceptanceCalls.get() == acceptances
            fixture.authority.startCalls.get() == 0
            deletions.empty
        }

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        entry << Entry.values()
    }

    private static Policy<String> callPolicy() {
        new Policy<String>(Field, PROFILE, { String account, CallPolicy.Sink<Field> sink ->
            sink.put(Field.ACCOUNT, account)
        }, FIXED)
    }

    private static Scenario scenarioFor(Entry entry, BatchTestData fixture, BatchClient client, List<BatchObject> deletions) {
        return switch (entry) {
            case Entry.UPLOAD -> {
                def stage = fixture.uploadStage()
                def path = stage.fields().request().path()
                fixture.acceptWrite(path)
                yield new Scenario(path, { BatchOptions options -> client.upload(stage, options).outcome() })
            }
            case Entry.CREATE_FILE -> {
                def stage = fixture.creationStage()
                def path = stage.fields().request().path()
                fixture.acceptWrite(path)
                yield new Scenario(path, { BatchOptions options -> client.createFile(stage, options).outcome() })
            }
            case Entry.LOOKUP -> {
                def attempt = originalAttempt(fixture.uploadStage())
                fixture.authority.consume(attempt)
                def match = fixture.match(attempt)
                fixture.protocol.lookups['found'] = {
                    new BatchProtocol.LookupPage([match], Optional.empty(), fixture.bounds)
                }
                def path = '/lookup/1'
                fixture.enqueue(PeerRoute.get(path), PeerReply.json(response('found')))
                yield new Scenario(path, { BatchOptions options -> client.lookup(attempt.original(), options) })
            }
            case Entry.STATUS -> {
                def batch = fixture.accepted()
                fixture.protocol.statuses['pending'] = new BatchProtocol.StatusResponse.Pending(batch.id(), new RemoteFileId(FILE))
                fixture.enqueue(PeerRoute.get(STATUS_PATH), PeerReply.json(response('pending')))
                yield new Scenario(STATUS_PATH, { BatchOptions options -> client.status(batch, options) })
            }
            case Entry.RETRIEVE -> {
                def read = fixture.read(fixture.accepted())
                fixture.protocol.resultIdentity = fixture.exact()
                fixture.enqueue(PeerRoute.get(RESULT_PATH), PeerReply.ndjson(''))
                yield new Scenario(RESULT_PATH, { BatchOptions options -> client.retrieve(read, options) })
            }
            case Entry.CLEANUP -> {
                BatchObject target = fixture.file().cleanupTarget()
                fixture.authority.delete = { BatchObject object, ExchangeId exchange ->
                    deletions.add(object)
                    Optional.of([
                        object: { object },
                        exchange: { exchange },
                        confirmAbsence: { ignored -> true }
                    ] as BatchAttemptAuthority.DeletionHandoff)
                }
                def locator = (ObjectLocator.Versioned) target.locator()
                String generation = locator.version().text()
                def path = "/delete/${target.id()}/${generation}".toString()
                fixture.enqueue(PeerRoute.delete(path), PeerReply.json('{"absent":"' + target.id() +
                    '","generation":"' + generation + '"}'))
                yield new Scenario(path, { BatchOptions options -> client.clean(target, options) })
            }
        }
    }

    private record Scenario(String path, Closure<Object> exchange) {}

    private enum Entry {
        UPLOAD(BatchSubmission.Accepted, new BatchSubmission.StoppedBeforeHandoff(ADMISSION)),
        CREATE_FILE(BatchSubmission.Accepted, new BatchSubmission.StoppedBeforeHandoff(ADMISSION)),
        LOOKUP(BatchLookup.Found, new BatchLookup.Uncertain()),
        STATUS(BatchStatus.Pending, new BatchStatus.Unavailable()),
        RETRIEVE(BatchRetrieval.Ended, new BatchRetrieval.Unavailable()),
        CLEANUP(BatchCleanup.State, BatchCleanup.State.UNAVAILABLE)

        final Class<?> successType
        final Object refusal

        Entry(Class<?> successType, Object refusal) {
            this.successType = successType
            this.refusal = refusal
        }
    }
}
