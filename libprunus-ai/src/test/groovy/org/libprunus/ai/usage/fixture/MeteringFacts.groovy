package org.libprunus.ai.usage.fixture

import static org.libprunus.ai.usage.QuantitySource.PROVIDER_FIELD

import org.libprunus.ai.usage.*

final class MeteringFacts {

    static QuantityCoverage coverage(Number reported, Number unreported = 0, Number notApplicable = 0) {
        new QuantityCoverage(reported as BigInteger, MissingQuantities.builder()
                .unreported(unreported as BigInteger).notApplicable(notApplicable as BigInteger).build())
    }

    static MeteredTotal total(Dimension dimension, Number amount, QuantityCoverage coverage,
                              QuantitySource source = PROVIDER_FIELD) {
        new MeteredTotal(dimension, amount as BigInteger, coverage, source)
    }

    static MeteringGroup.Builder group(Number count, List<MeteredTotal> totals,
                                       WriteTierShape shape = WriteTierShape.ABSENT, List<UsageCheck> checks = []) {
        MeteringGroup.builder().observations(new ObservationCount(count as BigInteger))
                .writeTierShape(shape).totals(totals).checks(checks)
    }
}
