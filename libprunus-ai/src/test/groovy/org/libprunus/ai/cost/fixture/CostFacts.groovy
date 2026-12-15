package org.libprunus.ai.cost.fixture

import static org.libprunus.ai.cost.Overlap.SEPARATE
import static org.libprunus.ai.cost.RateMode.INDEPENDENT
import static org.libprunus.ai.cost.RateUnit.ONE
import static org.libprunus.ai.cost.WriteAccounting.ADDED_TO_ORDINARY
import static org.libprunus.ai.usage.QuantitySource.PROVIDER_FIELD

import org.libprunus.ai.cost.*
import org.libprunus.ai.identity.*
import org.libprunus.ai.usage.*

final class CostFacts {

    static final Currency USD = Currency.getInstance('USD')
    static final Currency EUR = Currency.getInstance('EUR')
    static final ContextBand SMALL = new ContextBand('small')
    static final ContextBand LARGE = new ContextBand('large')

    static PriceMatch match(Map overrides = [:], PriceMatch.Builder builder = PriceMatch.builder()) {
        def unsupported = overrides.keySet() - ['model', 'revision', 'operation', 'processing', 'region', 'rule']
        assert unsupported.isEmpty()
        builder
                .model(new ModelKey(overrides.getOrDefault('model', 'example-model')))
                .revision(new ModelRevision(overrides.getOrDefault('revision', 'revision-a')))
                .operation(overrides.getOrDefault('operation', Operation.GENERATE) as Operation)
                .processing(new ProcessingId(overrides.getOrDefault('processing', 'standard')))
                .region(overrides.getOrDefault('region', 'region-a') as String)
                .rule(new MeteringRuleId(overrides.getOrDefault('rule', 'billing-a')))
                .build()
    }

    static PriceVersion.Builder versionBuilder(String version, List<PriceSchedule> schedules,
                                               Currency currency = USD) {
        def builder = PriceVersion.builder()
                .identity(new PriceIdentity(new CatalogId('example-catalog'), new PriceVersionId(version)))
                .schedules(schedules)
        if (currency != null) {
            builder.currency(currency)
        }
        builder
    }

    static PriceBasis pinned(PriceSchedule schedule, Currency currency = USD, String version = 'price-a') {
        new PriceBasis.Pinned(versionBuilder(version, [schedule], currency).build())
    }

    static PriceSchedule schedule(PricingTerms independent, PriceMatch priceMatch = match()) {
        PriceSchedule.builder().match(priceMatch).independent(independent).bands(Map.of()).build()
    }

    static PriceSchedule.Builder banded(PricingTerms independent, Map<ContextBand, PricingTerms> bands,
                                        MissingContextBand missing = new MissingContextBand.Unpriced(),
                                        PriceMatch priceMatch = match()) {
        def context = new ContextRule(selection(Dimension.TOTAL_INPUT),
                [new ContextThreshold(SMALL, 100G), new ContextThreshold(LARGE, 200G)], missing)
        PriceSchedule.builder().match(priceMatch).independent(independent).context(context).bands(bands)
    }

    static PricingTerms terms(List<Rate> rates = [], WriteAccounting writes = ADDED_TO_ORDINARY,
                              Overlap reasoning = SEPARATE, Overlap searchContent = SEPARATE,
                              List<SearchCharge> search = []) {
        PricingTerms.builder().rates(rates).writes(writes).reasoning(reasoning)
                .searchContent(searchContent).search(search).build()
    }

    static QuantitySelection selection(Dimension dimension, Set<QuantitySource> sources = Set.of(PROVIDER_FIELD)) {
        new QuantitySelection(dimension, sources)
    }

    static Rate rate(Dimension dimension, BigDecimal amount, RateUnit unit = ONE,
                     Set<QuantitySource> sources = Set.of(PROVIDER_FIELD)) {
        def rate = amount == null ? Optional.empty() : Optional.of(new UnitRate(amount, unit))
        new Rate(selection(dimension, sources), rate, INDEPENDENT)
    }

    static SearchCharge searchRate(BigDecimal amount, String unit = 'billable-request',
                                   String conversion = 'conversion-a') {
        new SearchCharge(selection(Dimension.SEARCH), Optional.ofNullable(amount == null ? null : new UnitRate(amount, ONE)),
                new SearchBillingUnit(unit), new SearchConversionVersion(conversion))
    }

    static CostInput input(PriceBasis basis, Metering metering, PriceMatch priceMatch = match(),
                           boolean verified = true) {
        CostInput.builder().pricing(basis).match(priceMatch).metering(metering).profileVerified(verified).build()
    }

    static Metering.Call call(Map<Dimension, Object> original = [:], Map<Dimension, Long> derived = [:],
                             WriteTierShape shape = WriteTierShape.ABSENT, List<UsageCheck> checks = []) {
        def builder = NormalizedUsage.builder().writeTierShape(shape)
        original.each { dimension, value ->
            builder.quantity(dimension, value instanceof Quantity
                    ? (Quantity) value : new Quantity.Reported(value as long, PROVIDER_FIELD))
        }
        derived.each { dimension, value ->
            builder.derivedQuantity(dimension, new Quantity.Reported(value, QuantitySource.DERIVED))
        }
        checks.each { builder.check(it) }
        new Metering.Call(builder.build())
    }

    static CostResult expected(Currency currency, BigDecimal amount, Set<CostIssue> issues = Set.of()) {
        def builder = CostResult.builder().issues(issues)
        if (currency != null) {
            builder.currency(currency)
        }
        if (amount != null) {
            builder.subtotal(amount)
        }
        builder.build()
    }
}
