package org.libprunus.ai.client

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.catalog.fixture.CatalogTestData.toolOutputBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.mediaBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.offeredTools
import static org.libprunus.ai.request.fixture.RequestTestData.toolBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.utf8
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyBuilder

import java.security.MessageDigest
import org.libprunus.ai.catalog.*
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.reasoning.ReasoningEffort
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.request.InstructionVersion
import org.libprunus.ai.request.MediaType
import org.libprunus.ai.request.ReasoningRequest
import org.libprunus.ai.request.SearchRequest
import org.libprunus.ai.request.SummarySelection
import org.libprunus.ai.request.ToolReference
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.request.VersionedText
import org.libprunus.ai.schema.Strictness
import org.libprunus.ai.search.DomainName
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonObject
import spock.lang.AutoCleanup
import spock.lang.Specification

class CallPreparationCapabilitiesIntegrationSpec extends Specification {
    private static final DomainName APPROVED_SEARCH_DOMAIN = new DomainName('example.org')
    private static final SearchDomains.Named ALLOWED_DOMAINS = new SearchDomains.Named([APPROVED_SEARCH_DOMAIN])

    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def 'unsupported reply settings cannot produce a frozen request on the chosen route'() {
        given:
        def client = host.client()
        def request = host.request(generation: changes)

        when:
        def result = client.prepare(request)

        then:
        verifyAll {
            result == new Preparation.Refused(reason)
            host.peer.requests().empty
        }

        where:
        changes                                                                       || reason
        [format: new AnswerFormat.JsonObject()]                                       || PreparationProblem.CAPABILITY_UNSUPPORTED
        [format: new AnswerFormat.JsonText(new JsonObject([]))]                        || PreparationProblem.CAPABILITY_UNSUPPORTED
        [format: new AnswerFormat.JsonSchema(new JsonObject([]), Strictness.STRICT)]   || PreparationProblem.CAPABILITY_UNSUPPORTED
        [reasoning: new ReasoningRequest(Optional.of(ReasoningEffort.HIGH), SummarySelection.OMIT)] || PreparationProblem.CAPABILITY_UNSUPPORTED
        [reasoning: new ReasoningRequest(Optional.empty(), SummarySelection.REQUEST)] || PreparationProblem.CAPABILITY_UNSUPPORTED
        [tools: offeredTools(selection: ToolSelectionMode.PARALLEL)]                   || PreparationProblem.CAPABILITY_UNSUPPORTED
        [tools: offeredTools(tools: [toolBuilder(strictness: Strictness.RELAXED).build()])] || PreparationProblem.SCHEMA_OR_TOOL_LIMIT
    }

    def 'an advertised schema format still requires its selected strictness'() {
        given:
        def client = host.client(toolsAndOutput: toolOutputBuilder().answers(Set.of(AnswerKind.JSON_SCHEMA))
            .strictness(Set.of(Strictness.STRICT)).build())
        def request = host.request(generation: [format: new AnswerFormat.JsonSchema(new JsonObject([]), strictness)])

        when:
        def result = client.prepare(request)

        then:
        verifyAll {
            if (strictness == Strictness.STRICT) {
                assert result instanceof Preparation.Prepared
                assert result.call().request().body() == utf8('{"prompt":"Écrire «a»."}')
            } else {
                assert result == new Preparation.Refused(PreparationProblem.CAPABILITY_UNSUPPORTED)
            }
            host.peer.requests().empty
        }

        where:
        strictness << Strictness.values()
    }

    def 'only supported media with the exact registered digest reaches provider projection'() {
        given:
        def content = utf8('media bytes')
        def hash = Bytes.copyOf(MessageDigest.getInstance('SHA-256').digest(content.toArray()))
        def media = mediaBuilder(type: new MediaType(mime), content: content,
            contentHash: correct ? hash : Bytes.copyOf(new byte[32])).build()
        def client = host.client(toolsAndOutput: toolOutputBuilder().media(supported).build())

        when:
        def result = client.prepare(host.request(generation: [media: [media]]))

        then:
        verifyAll {
            result == new Preparation.Refused(reason)
            host.peer.requests().empty
        }

        where:
        mime              | supported              | correct || reason
        'application/pdf' | Set.of(MediaKind.PDF)  | true    || PreparationProblem.TRANSPORT_UNREPRESENTABLE
        'image/jpeg'      | Set.of(MediaKind.JPEG) | true    || PreparationProblem.TRANSPORT_UNREPRESENTABLE
        'image/png'       | Set.of(MediaKind.PNG)  | false   || PreparationProblem.CALL_INVALID
        'image/png'       | Set.of(MediaKind.JPEG) | true    || PreparationProblem.CAPABILITY_UNSUPPORTED
        'text/plain'      | Set.of(MediaKind.PNG)  | true    || PreparationProblem.CAPABILITY_UNSUPPORTED
    }

    def 'registered search must be encodable at the requested mode and stay within the approved domains'() {
        given:
        def capability = SearchCapabilities.builder().domains([(SearchMode.NETWORK): ALLOWED_DOMAINS])
            .canForceSearch(canForce).build()
        def client = host.client(search: capability)
        def request = host.request(generation: [search: search])

        when:
        def result = client.prepare(request)

        then:
        verifyAll {
            if (reason == null) {
                result instanceof Preparation.Prepared
                result.call().request().body() == utf8('{"prompt":"Écrire «a»."}')
            } else {
                result == new Preparation.Refused(reason)
            }
            host.peer.requests().empty
        }

        where:
        search                                                                                       | canForce || reason
        new SearchRequest.OnDemand(SearchMode.NETWORK, ALLOWED_DOMAINS)                               | false    || null
        new SearchRequest.OnDemand(SearchMode.OFFLINE, ALLOWED_DOMAINS)                               | false    || PreparationProblem.CAPABILITY_UNSUPPORTED
        new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All())                      | false    || PreparationProblem.CAPABILITY_UNSUPPORTED
        new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.Named([new DomainName('example.invalid')])) | false || PreparationProblem.CAPABILITY_UNSUPPORTED
        new SearchRequest.Forced(SearchMode.NETWORK, ALLOWED_DOMAINS)                                 | false    || PreparationProblem.CAPABILITY_UNSUPPORTED
        new SearchRequest.Forced(SearchMode.NETWORK, ALLOWED_DOMAINS)                                 | true     || null
    }

    def 'independent logical tool names cannot share the same projected wire name'() {
        given:
        def first = toolBuilder().build()
        def left = toolBuilder(reference: new ToolReference('lookup.entry', first.reference().contentHash())).build()
        def right = toolBuilder(reference: new ToolReference(other, first.reference().contentHash())).build()
        def selected = offeredTools(tools: [left, right], selection: ToolSelectionMode.PARALLEL)
        def client = host.client(toolsAndOutput: toolOutputBuilder().tools(Set.of(ToolCount.PARALLEL))
            .strictness(Set.of(Strictness.STRICT)).build())

        when:
        def result = client.prepare(host.request(tools: selected))

        then:
        verifyAll {
            if (names == null) {
                assert result == new Preparation.Refused(PreparationProblem.SCHEMA_OR_TOOL_LIMIT)
            } else {
                assert result instanceof Preparation.Prepared
                def body = UTF_8.decode(result.call().request().body().asReadOnlyBuffer()).toString()
                assert (body =~ /"name":"([^"]+)"/).collect { it[1] } == names
            }
            host.peer.requests().empty
        }

        where:
        other          || names
        'lookup.other' || ['lookup_entry', 'lookup_other']
        'lookup_entry' || null
    }

    def 'a bound instruction identical to the registered bytes prepares'() {
        given:
        def client = host.client()
        def original = host.instruction
        def candidate = new VersionedText(original.version(), original.text())

        when:
        def result = client.prepare(host.request(instruction: candidate))

        then:
        verifyAll {
            result instanceof Preparation.Prepared
            result.call().request().body() == utf8('{"prompt":"Écrire «a»."}')
            host.peer.requests().empty
        }
    }

    def 'a bound instruction differing from the registered bytes is refused even when a multibyte character keeps its width'() {
        given:
        def client = host.client()
        def original = host.instruction
        def candidate = new VersionedText(original.version(), original.text().replace(before, after))

        when:
        def result = client.prepare(host.request(instruction: candidate))

        then:
        verifyAll {
            result == new Preparation.Refused(PreparationProblem.CALL_INVALID)
            host.peer.requests().empty
        }

        where:
        before | after
        'É'    | 'È'
        'É'    | 'Ö'
        '«'    | '»'
        '.'    | '…'
    }

    def 'a bound instruction with a changed version is refused'() {
        given:
        def client = host.client()
        def original = host.instruction
        def candidate = new VersionedText(new InstructionVersion('kite/answer/2'), original.text())

        when:
        def result = client.prepare(host.request(instruction: candidate))

        then:
        verifyAll {
            result == new Preparation.Refused(PreparationProblem.CALL_INVALID)
            host.peer.requests().empty
        }
    }

    def 'a batch delivery selection cannot be prepared by the single-call entry'() {
        given:
        def client = host.client()

        when:
        def result = client.prepare(host.request(delivery: Delivery.BATCH))

        then:
        result == new Preparation.Refused(PreparationProblem.CALL_INVALID)
        host.peer.requests().empty
    }

    def 'physical slot requirements apply to the matching invocation without choosing a slot implicitly'() {
        given:
        def scope = new CapabilityScope(host.operationRoute, invocation)
        def physical = new PhysicalResourceConstraint(scope, topologyBuilder().build())
        def client = host.client(physical: [physical])

        when:
        def result = client.prepare(host.request())

        then:
        verifyAll {
            if (restricted) {
                assert result == new Preparation.Refused(PreparationProblem.TRANSPORT_UNREPRESENTABLE)
            } else {
                assert result instanceof Preparation.Prepared
                assert result.call().request().body() == utf8('{"prompt":"Écrire «a»."}')
            }
            host.peer.requests().isEmpty()
        }

        where:
        invocation                              || restricted
        Optional.empty()                        || true
        Optional.of(InvocationKind.ANSWER_ONLY) || true
        Optional.of(InvocationKind.INITIAL)     || false
    }
}
