package org.libprunus.ai.protocol

import static org.libprunus.ai.catalog.fixture.CatalogTestData.*
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.*

import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.catalog.*
import org.libprunus.ai.identity.*
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.protocol.fixture.BatchTestProtocol
import org.libprunus.ai.routing.CacheIsolation
import org.libprunus.ai.routing.ProxyTarget
import spock.lang.Specification

class ProtocolRegistrationSpec extends Specification {
    private enum Selection { ORIGINAL, PROXIED, STREAM, UNREGISTERED, DIFFERENT_MODEL, DIFFERENT_ROUTE, DIFFERENT_DESTINATION, DIFFERENT_ORIGIN }

    def "registration refuses a missing #subject before use"() {
        given:
        def log = new RefusalLogCapture()

        when:
        ProtocolRegistration.builder().model(suppliedModel).endpoint(suppliedEndpoint).build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        suppliedModel | suppliedEndpoint     || subject                 | message
        null          | registeredEndpoint() || 'model registration'    | 'Model registration is required'
        model()       | null                 || 'endpoint registration' | 'Endpoint registration is required'
    }

    def "refuses construction when the supplied endpoint differs from the model endpoint"() {
        given:
        def endpoint = registeredEndpoint(destination: destination('kite-account', new EndpointId('other-endpoint')))

        def log = new RefusalLogCapture()

        when:
        registered(endpoint: endpoint)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Registration endpoint differs from the destination'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'registration endpoint')

        cleanup:
        log?.close()

    }

    def "only the installed direct rank pool qualifies its exact registration and build"() {
        given:
        def route = new OperationRoute(Operation.RERANK, Delivery.SINGLE, SINGLE.processing())
        def model = model(routes: [(route): model().routes()[SINGLE]])
        def endpoint = registeredEndpoint()
        def pool = new VerifiedDirectRoute.RankPool(model, route, endpoint.origin(), endpoint.destination(),
            'pinned', { Optional.empty() })
        def registration = ProtocolRegistration.builder().model(model).endpoint(endpoint)
            .directRoutes({ id, requested -> Optional.of(pool) }).build()

        when:
        def qualified = registration.verifiedDirectRoute(route, 'pinned')

        then:
        qualified.present
        registration.verifiedDirectRoute(route, 'other').empty
        registration.verifiedDirectRoute(SINGLE, 'pinned').empty
        ProtocolRegistration.builder().model(model).endpoint(endpoint).build().verifiedDirectRoute(route, 'pinned').empty
    }

    def 'the direct proof is available only from the pool matching the installed route, model and endpoint'() {
        given:
        def route = new OperationRoute(Operation.RERANK, Delivery.SINGLE, SINGLE.processing())
        def other = new OperationRoute(Operation.RERANK, Delivery.SINGLE, new ProcessingId('elsewhere'))
        def ranking = model(routes: [(route): model().routes()[SINGLE]])
        def endpoint = selection == Selection.PROXIED ? registeredEndpoint(proxy:
            new ProxyTarget(InetSocketAddress.createUnresolved('example.org', 8080))) : registeredEndpoint()
        def pool = new VerifiedDirectRoute.RankPool(
            selection == Selection.DIFFERENT_MODEL ? model(displayName: 'Neighbor', routes: ranking.routes()) : ranking,
            selection == Selection.DIFFERENT_ROUTE ? other : route,
            selection == Selection.DIFFERENT_ORIGIN ? URI.create('https://example.invalid') : endpoint.origin(),
            selection == Selection.DIFFERENT_DESTINATION ? destination('other-account') : endpoint.destination(),
            'pinned', { Optional.empty() })
        def lookups = []
        def registration = ProtocolRegistration.builder().model(ranking).endpoint(endpoint)
            .directRoutes({ id, requested -> lookups.add([id, requested]); Optional.of(pool) }).build()
        def requested = switch (selection) {
            case Selection.STREAM -> new OperationRoute(Operation.RERANK, Delivery.STREAM, route.processing())
            case Selection.UNREGISTERED -> other
            default -> route
        }

        when:
        def qualified = registration.verifiedDirectRoute(requested, 'pinned')

        then:
        verifyAll {
            qualified.isPresent() == (selection == Selection.ORIGINAL)
            lookups == (consulted ? [[ranking.identity(), route]] : [])
        }

        where:
        selection                       || consulted
        Selection.ORIGINAL              || true
        Selection.PROXIED               || false
        Selection.STREAM                || false
        Selection.UNREGISTERED          || false
        Selection.DIFFERENT_MODEL       || true
        Selection.DIFFERENT_ROUTE       || true
        Selection.DIFFERENT_DESTINATION || true
        Selection.DIFFERENT_ORIGIN      || true
    }

    def 'compiled endpoint identity distinguishes each deployment coordinate'() {
        given:
        def first = registered().endpoint()
        def other = registered(endpoint: registeredEndpoint(changes)).endpoint()

        when:
        def equals = first.equals(other)

        then:
        verifyAll {
            equals == same
            other.equals(first) == same
            ([first, other] as Set).size() == (same ? 1 : 2)
        }

        where:
        changes                                      || same
        [:]                                          || true
        [destination: destination('other-account')] || false
        [origin: URI.create('https://example.invalid')] || false
        [cacheDomain: new CacheDomain('neighbor')]   || false
        [isolation: CacheIsolation.VERIFIED_PRIVATE] || false
    }

    def "a registered file route compiles its batch profile and projects a member on the pinned model"() {
        given:
        def fixture = new BatchTestData()
        def original = fixture.registration
        def valid = provider([PROTOCOL]) { BatchTestProtocol.plan(it, fixture.protocol) }

        when:
        def selected = ProtocolCompiler.compile([valid], [original], fixture.bounds).plans().first()
        def projected = selected.projectRequest(BATCH, fixture.member('valid-member').request())

        then:
        selected.batchProtocol(BATCH).orElseThrow().is(fixture.protocol)
        projected.original().route().model() == original.model().identity()
        fixture.peer.requests().empty

        cleanup:
        fixture?.close()
    }

    def "a registered file route refuses a compiled batch profile with #defect"() {
        given:
        def fixture = new BatchTestData()
        def original = fixture.registration
        def wrong = provider([PROTOCOL]) { BatchTestProtocol.plan(it, codec, operations, route) }

        when:
        ProtocolCompiler.compile([wrong], [original], fixture.bounds)

        then:
        thrown(IllegalArgumentException)
        fixture.peer.requests().empty

        cleanup:
        fixture?.close()

        where:
        defect           | codec                    | operations                                                         | route
        'a single route' | new BatchTestProtocol(2) | Set.of(AdmissionOperation.UPLOAD, AdmissionOperation.FILE_CREATION) | SINGLE
        'no create flag' | new BatchTestProtocol(2) | Set.of(AdmissionOperation.UPLOAD)                                   | BATCH
        'no upload flag' | new BatchTestProtocol(2) | Set.of(AdmissionOperation.FILE_CREATION)                            | BATCH
        'zero page cap'  | new BatchTestProtocol(0) | Set.of(AdmissionOperation.UPLOAD, AdmissionOperation.FILE_CREATION) | BATCH
    }
}
