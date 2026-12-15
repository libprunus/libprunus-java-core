package org.libprunus.ai.outcome.fixture

import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.UsageNormalizer.InputPartition.UNVERIFIED
import static org.libprunus.ai.usage.UsageNormalizer.WriteContainer.OBJECT

import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.ProviderItemId
import org.libprunus.ai.identity.ProviderResponseId
import org.libprunus.ai.outcome.*
import org.libprunus.ai.usage.NormalizedUsage
import org.libprunus.ai.usage.UsageNormalizer
import org.libprunus.core.bytes.Bytes

final class OutcomeFacts {

    static RedirectResponse emptyTemporaryRedirect(ExchangeId exchange, ReceptionLimits limits) {
        int status = 307
        new RedirectResponse(exchange, status, ReceivedHeaders.builder(limits).build(),
                Bytes.copyOf(new byte[0]), TransportEvidence.builder().status(status).build(), limits)
    }

    static NormalizedUsage usage() {
        UsageNormalizer.builder().inputPartition(UNVERIFIED).writeContainer(OBJECT)
                .number(CACHE_WRITE_FIVE_MINUTES, '148').number(CACHE_WRITE_ONE_HOUR, '100')
                .number(OUTPUT, '0').build()
    }

    static Observation observation(TransportEvidence transport) {
        Observation.builder().processing(new ObservedProcessing.Unverified()).usage(usage()).transport(transport).build()
    }

    static ProviderResponseId responseId() {
        new ProviderResponseId('response-original')
    }

    static SearchAction.Search searchAction(Map fields = [:]) {
        def values = [queries: [], reportedQuery: null, sources: []] + fields
        new SearchAction.Search(values.queries, Optional.ofNullable(values.reportedQuery), values.sources)
    }

    static SearchAction.Search boundedSearchAction(Map fields, ConstructionBounds bounds) {
        def values = [queries: [], reportedQuery: null, sources: []] + fields
        new SearchAction.Search(values.queries, Optional.ofNullable(values.reportedQuery), values.sources, bounds)
    }

    static SearchObservation searchObservation(Map fields = [:]) {
        def values = [item: 'result-panel', status: SearchItemStatus.COMPLETED,
                      target: 'https://example.org/article',
                      reasons: [SearchIncompleteReason.FIELDS_MISSING]] + fields
        def identity = new SearchIdentity(responseId(), new ProviderItemId(values.item))
        def action = new SearchAction.Open(new ReportedUrl.Value(values.target))
        new SearchObservation(identity, values.status, action,
            new SearchObservation.CompletenessReasons(Set.copyOf(values.reasons)))
    }

    static AnswerCitation citation(String item, int contentIndex) {
        new AnswerCitation(new AnswerContentIdentity(responseId(), new ProviderItemId(item), contentIndex),
                Optional.empty(), new SearchCitation(new ReportedUrl.Value("https://example.invalid/${item}".toString()),
                Optional.empty(), false, Optional.empty()))
    }
}
