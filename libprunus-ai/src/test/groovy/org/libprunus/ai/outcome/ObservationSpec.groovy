package org.libprunus.ai.outcome

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.outcome.SearchItemStatus.COMPLETED
import static org.libprunus.ai.outcome.fixture.OutcomeFacts.searchObservation
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList
import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.QuantitySource.*

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.identity.ProviderItemId
import org.libprunus.ai.identity.ProviderResponseId
import org.libprunus.ai.identity.fixture.IdentityTestData
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.outcome.fixture.OutcomeFacts
import org.libprunus.ai.usage.Quantity
import org.libprunus.ai.usage.UsageNormalizer
import spock.lang.Specification

class ObservationSpec extends Specification {

    private enum MissingFact {
        PROCESSING('observed processing'), USAGE('normalized usage'), TRANSPORT('transport evidence')

        final String subject

        MissingFact(String subject) { this.subject = subject }
    }

    def "assembly refuses missing #missing.subject"() {
        given:
        def builder = switch (missing) {
            case MissingFact.PROCESSING -> Observation.builder().usage(OutcomeFacts.usage())
                .transport(TransportEvidence.builder().build())
            case MissingFact.USAGE -> Observation.builder().processing(new ObservedProcessing.Unverified())
                .transport(TransportEvidence.builder().build())
            case MissingFact.TRANSPORT -> Observation.builder().processing(new ObservedProcessing.Unverified())
                .usage(OutcomeFacts.usage())
        }
        def log = new RefusalLogCapture(Observation.packageName)

        when:
        builder.build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), missing.subject)

        cleanup:
        log?.close()

        where:
        missing                || message
        MissingFact.PROCESSING || 'Observed processing is required'
        MissingFact.USAGE      || 'Normalized usage is required'
        MissingFact.TRANSPORT  || 'Transport evidence is required'
    }

    def "assembled observation projects original and derived usage with search and citations in supplied order"() {
        given:
        def usage = OutcomeFacts.usage()
        def response = new ResponseIdentity(OutcomeFacts.responseId(), IdentityTestData.model())
        def processing = new ObservedProcessing.Verified(new ProcessingId('observed-processing'),
                ProcessingEvidenceBasis.TRUSTED_RESPONSE)
        def citations = [OutcomeFacts.citation('answer-z', 2), OutcomeFacts.citation('answer-a', 0)]
        def expectedCitations = citations.toList()

        when:
        def builder = Observation.builder()
        def search = [searchItem('search-z'), searchItem('search-a')]
        def expectedSearch = search.toList()
        def transport = TransportEvidence.builder().status(200).build()
        def observation = builder.response(response).processing(processing).usage(usage).transport(transport)
                .search(search).answerCitations(citations).searchExecution(SearchExecution.EXECUTED)
                .reasoningSummary('summary').accompanyingText('text beside answer').build()
        search.clear()
        citations.reverse(true)

        then:
        verifyAll {
            observation.response() == Optional.of(response)
            observation.processing() == processing
            observation.usage().is(usage)
            observation.usage().quantity(OUTPUT) == new Quantity.Reported(0, PROVIDER_FIELD)
            observation.usage().quantity(CACHE_WRITE) == new Quantity.Unreported()
            observation.usage().derivedQuantity(CACHE_WRITE) == Optional.of(new Quantity.Reported(248, DERIVED))
            observation.usage().quantity(SEARCH) == new Quantity.Unreported()
            observation.transport().is(transport)
            observation.search() == expectedSearch
            observation.answerCitations() == expectedCitations
            observation.searchExecution() == Optional.of(SearchExecution.EXECUTED)
            observation.reasoningSummary() == Optional.of('summary')
            observation.accompanyingText() == Optional.of('text beside answer')
        }
    }

    def "assembly preserves absence and distinguishes it from explicit search execution facts"() {
        given:
        def usage = OutcomeFacts.usage()
        def processing = new ObservedProcessing.Unverified()

        when:
        def builder = Observation.builder().processing(processing).usage(usage).transport(TransportEvidence.builder().build())
        if (execution != null) {
            builder.searchExecution(execution)
        }
        def observation = builder.build()

        then:
        verifyAll {
            observation.response().isEmpty()
            observation.processing() == processing
            observation.search().isEmpty()
            observation.answerCitations().isEmpty()
            observation.searchExecution() == Optional.ofNullable(execution)
            observation.reasoningSummary().isEmpty()
            observation.accompanyingText().isEmpty()
        }

        where:
        execution << [null, SearchExecution.NOT_EXECUTED, SearchExecution.UNVERIFIED]
    }

    def "assembly refuses the first citation over the construction item limit"() {
        given:
        def citations = Collections.nCopies(1_025, OutcomeFacts.citation('answer', 0))

        when:
        Observation.builder().processing(new ObservedProcessing.Unverified()).usage(OutcomeFacts.usage())
                .transport(TransportEvidence.builder().build()).answerCitations(citations).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Collection exceeds the construction item limit'
    }

    def "observations compare independently assembled search facts by value"() {
        given:
        def original = withSearch(searchObservation())
        def compared = withSearch(searchObservation(changes))

        when:
        def matches = original.equals(compared)

        then:
        matches == expected
        compared.equals(original) == expected
        !expected || original.hashCode() == compared.hashCode()

        where:
        changes                        || expected
        [:]                            || true
        [item: 'separate-result-item'] || false
    }

    private static Observation withSearch(SearchObservation item) {
        Observation.builder().processing(new ObservedProcessing.Unverified()).usage(OutcomeFacts.usage())
            .transport(TransportEvidence.builder().build()).search([item]).build()
    }

    private static SearchObservation searchItem(String name) {
        new SearchObservation(new SearchIdentity(OutcomeFacts.responseId(), new ProviderItemId(name)),
                COMPLETED, new SearchAction.Open(new ReportedUrl.Value("https://example.invalid/${name}".toString())),
                new SearchObservation.CompletenessReasons([] as Set))
    }

    def "observation builder refuses #scenario with one sanitized DEBUG event and retains its facts"() {
        given:
        def log = new RefusalLogCapture(Observation.packageName)
        def transport = TransportEvidence.builder().providerCode(PROBE).build()
        def citation = OutcomeFacts.citation(PROBE, 0)
        def item = new SearchObservation(new SearchIdentity(OutcomeFacts.responseId(), new ProviderItemId(PROBE)),
                COMPLETED, new SearchAction.Open(new ReportedUrl.Absent()),
                new SearchObservation.CompletenessReasons(Set.of()))
        def bounds = withItems(cap)
        def entry = construction.invoke({ Observation.builder() }, { Observation.builder(bounds) })
        def builder = entry.processing(new ObservedProcessing.Unverified()).usage(OutcomeFacts.usage())
                .transport(transport).search([item]).answerCitations([citation])

        when:
        field.set(builder, unreadableList(cap + 1))

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), subject)

        when:
        def retained = builder.build()

        then:
        retained.search() == [item]
        retained.answerCitations() == [citation]

        cleanup:
        log?.close()

        where:
        [[field, scenario, subject], [construction, cap]] << [
            [[Field.SEARCH, 'search count', 'search observation count'],
             [Field.CITATIONS, 'citation count', 'answer citation count']],
            [[ConstructionEntryPoint.DEFAULT, 1_024], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
        ].combinations()
    }

    def "observation retains #cap #field entries at its inclusive cap"() {
        given:
        def bounds = withItems(cap)
        def transport = TransportEvidence.builder().build()
        def supplied = Collections.nCopies(cap, entry)
        def entryPoint = construction.invoke({ Observation.builder() }, { Observation.builder(bounds) })
        def builder = entryPoint.processing(new ObservedProcessing.Unverified())
                .usage(OutcomeFacts.usage()).transport(transport)

        when:
        def outcome = field.set(builder, supplied).build()

        then:
        field.retained(outcome) == supplied

        where:
        [[field, entry], [construction, cap]] << [
            [[Field.SEARCH, searchItem('search')], [Field.CITATIONS, OutcomeFacts.citation('answer', 0)]],
            [[ConstructionEntryPoint.DEFAULT, 1_024], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
        ].combinations()
    }

    def "observation equality compares #scenario by value"() {
        given:
        def search = searchItem('search-original')
        def original = comparisonObservation(search, [:])
        def compared = changes?.with { row -> comparisonObservation(search, row) }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        scenario | changes || equal
        'independent equivalent' | [:] || true
        'response' | [response: new ResponseIdentity(new ProviderResponseId('other-response'), IdentityTestData.model())] || false
        'processing' | [processing: new ObservedProcessing.Verified(new ProcessingId('other-processing'), ProcessingEvidenceBasis.TRUSTED_RESPONSE)] || false
        'usage' | [usage: UsageNormalizer.builder().inputPartition(UsageNormalizer.InputPartition.UNVERIFIED).writeContainer(UsageNormalizer.WriteContainer.OBJECT).number(OUTPUT, '1').build()] || false
        'transport' | [transport: TransportEvidence.builder().status(201).build()] || false
        'search' | [search: [searchItem('search-other')]] || false
        'answer citations' | [answerCitations: [OutcomeFacts.citation('other-answer', 0)]] || false
        'search execution' | [searchExecution: SearchExecution.NOT_EXECUTED] || false
        'reasoning summary' | [reasoningSummary: 'Other summary'] || false
        'accompanying text' | [accompanyingText: 'Other text'] || false
        'null' | null || false
    }

    private static Observation comparisonObservation(SearchObservation search, Map changes) {
        def fields = [
            response: new ResponseIdentity(OutcomeFacts.responseId(), IdentityTestData.model()),
            processing: new ObservedProcessing.Unverified(),
            usage: OutcomeFacts.usage(),
            transport: TransportEvidence.builder().status(200).build(),
            search: [search],
            answerCitations: [OutcomeFacts.citation('answer-original', 0)],
            searchExecution: SearchExecution.EXECUTED,
            reasoningSummary: 'Summary',
            accompanyingText: 'Text beside answer'
        ] + changes
        def builder = Observation.builder()
        fields.each { field, value -> builder."$field"(value) }
        builder.build()
    }
    private enum Field {
        SEARCH, CITATIONS

        Observation.Builder set(Observation.Builder builder, List entries) {
            switch (this) {
                case SEARCH: return builder.search(entries)
                case CITATIONS: return builder.answerCitations(entries)
            }
            throw new AssertionError(this)
        }

        List retained(Observation observation) {
            switch (this) {
                case SEARCH: return observation.search()
                case CITATIONS: return observation.answerCitations()
            }
            throw new AssertionError(this)
        }
    }
}
