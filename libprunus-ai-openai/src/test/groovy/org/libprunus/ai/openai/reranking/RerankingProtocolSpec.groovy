package org.libprunus.ai.openai.reranking

import static org.libprunus.ai.openai.registration.fixture.RerankingFixture.*

import java.time.Duration
import org.libprunus.ai.catalog.*
import org.libprunus.ai.identity.*
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.protocol.ProtocolRegistration
import org.libprunus.ai.reasoning.ReasoningEffort
import org.libprunus.ai.routing.CacheIsolation
import org.libprunus.ai.routing.EndpointAuthentication
import org.libprunus.ai.routing.EndpointRegistration
import org.libprunus.ai.schema.Strictness
import spock.lang.Specification

class RerankingProtocolSpec extends Specification {
    private enum Capability { TOOLS, ANSWERS, STRICTNESS, SCHEMA, MEDIA, EFFORT, SUMMARY, RETENTION, MISSING_POOL }

    def 'the verifier refuses a reranking registration that exceeds its pinned dedicated operation'() {
        given:
        def original = model()
        def endpoint = EndpointRegistration.builder().destination(DESTINATION).origin(URI.create('https://example.org'))
            .authentication(EndpointAuthentication.none())
            .region('local').sendDomain(new SendDomain('send')).quotaDomain(new QuotaDomain('quota')).cacheDomain(DOMAIN)
            .isolation(CacheIsolation.SHARED).connectTimeout(Duration.ofSeconds(5)).build()
        def tools = ToolOutputCapabilities.builder()
            .tools(capability == Capability.TOOLS ? Set.of(ToolCount.SINGLE) : Set.of(ToolCount.NONE))
            .answers(capability == Capability.ANSWERS ? Set.of(AnswerKind.TEXT) : Set.of())
            .strictness(capability == Capability.STRICTNESS ? Set.of(Strictness.STRICT) : Set.of())
            .schema(capability == Capability.SCHEMA ? Set.of(SchemaFeature.OBJECT) : Set.of())
            .media(capability == Capability.MEDIA ? Set.of(MediaKind.PNG) : Set.of()).build()
        def reasoning = ReasoningCapabilities.builder().summaries(capability == Capability.SUMMARY)
            .efforts(capability == Capability.EFFORT ? Set.of(ReasoningEffort.LOW) : Set.of())
            .mayOmit(true).protectedBlocks([]).build()
        def route = original.routes().get(ROUTE)
        def retention = RetentionPolicy.builder().mechanisms([(RetentionMechanism.PROMPT_CACHE):
            RetentionBounds.builder().minimumLife(Duration.ZERO).maximumRetention(Duration.ofSeconds(5)).erasures(Set.of()).build()]).build()
        def routes = capability == Capability.RETENTION ? [(ROUTE): RouteConstraints.builder()
            .cache(route.cache()).transport(route.transport()).retention(retention).build()] : original.routes()
        def model = ModelRegistration.builder().identity(original.identity()).endpoint(original.endpoint())
            .displayName(original.displayName()).protocol(original.protocol()).remoteModel(original.remoteModel())
            .namingRule(original.namingRule()).operations(original.operations()).toolsAndOutput(tools).reasoning(reasoning)
            .search(original.search()).processing(original.processing()).routes(routes).build()
        def registration = ProtocolRegistration.builder().model(model).endpoint(endpoint).build()
        def resolverCalls = []
        def provider = new RerankingProtocol(OpenAi.protocols().artifact(), 64)
        if (capability != Capability.MISSING_POOL) {
            registration = ProtocolRegistration.builder().model(model).endpoint(endpoint).directRoutes({ identity, selected ->
                resolverCalls.add(selected)
                Optional.empty()
            }).build()
        }

        when:
        provider.compile(registration)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == message
            resolverCalls.empty
        }

        where:
        capability              || message
        Capability.TOOLS        || 'Unsupported reranking model profile'
        Capability.ANSWERS      || 'Unsupported reranking model profile'
        Capability.STRICTNESS   || 'Unsupported reranking model profile'
        Capability.SCHEMA       || 'Unsupported reranking model profile'
        Capability.MEDIA        || 'Unsupported reranking model profile'
        Capability.EFFORT       || 'Unsupported reranking model profile'
        Capability.SUMMARY      || 'Unsupported reranking model profile'
        Capability.RETENTION    || 'Unsupported reranking route'
        Capability.MISSING_POOL || 'Missing verified direct reranking profile'
    }
}
